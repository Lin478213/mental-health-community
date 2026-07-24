package cn.heartisland.community.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.core.event.ContentCreatedEvent;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.entity.StoredFile;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.community.entity.CommunityComment;
import cn.heartisland.community.entity.CommunityPost;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.ApplicationEventPublisher;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

public class CommunityService {
    private static final int MAX_CONTENT = 10000;
    private final JdbcTemplate jdbc;
    private final LongSupplier idGenerator;
    private final EnvelopeCryptoService crypto;
    private final StoredFileService storedFiles;
    private final CommonSecurityProperties securityProperties;
    private final TransactionalAuditService auditService;
    private final TraceContextView traceContext;
    private final ApplicationEventPublisher events;

    public CommunityService(JdbcTemplate jdbc, LongSupplier idGenerator, EnvelopeCryptoService crypto,
                            StoredFileService storedFiles,
                            CommonSecurityProperties securityProperties, TransactionalAuditService auditService,
                            TraceContextView traceContext, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.idGenerator = idGenerator;
        this.crypto = crypto;
        this.storedFiles = storedFiles;
        this.securityProperties = securityProperties;
        this.auditService = auditService;
        this.traceContext = traceContext;
        this.events = events;
    }

    @Transactional
    public CommunityPost createPost(long userId, Set<String> roles, String content, boolean anonymous,
                                    List<String> topics, List<Long> imageFileIds, List<String> emotionTags) {
        String normalizedContent = content == null ? "" : content.trim();
        if (normalizedContent.isBlank() || normalizedContent.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("post content length is invalid");
        }
        long postId = idGenerator.getAsLong();
        Instant now = Instant.now();
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        List<Long> images = imageFileIds == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(imageFileIds));
        if (images.size() > 9) throw new IllegalArgumentException("too many post images");
        List<String> emotions = normalizeEmotions(emotionTags);
        if (images.stream().anyMatch(id -> id == null || id <= 0)) throw new IllegalArgumentException("invalid image id");
        List<StoredFile> activeImages = images.stream()
                .map(id -> storedFiles.activateOwned(id, userId, FilePurpose.POST_IMAGE)).toList();
        jdbc.update("""
                INSERT INTO post (id, author_id, content, visibility, moderation_status, is_anonymous, published_at,
                    created_at, updated_at, created_trace_id, updated_trace_id)
                VALUES (?, ?, ?, 'PUBLIC', 'PASSED', ?, ?, ?, ?, ?, ?)
                """, postId, anonymous ? null : userId, normalizedContent, anonymous, now, now, now, traceId, traceId);
        if (anonymous) {
            jdbc.update("""
                    INSERT INTO anonymous_identity_link (id, resource_type, resource_id, owner_lookup_token, ciphertext, created_at, created_trace_id)
                    VALUES (?, 'POST', ?, ?, ?, ?, ?)
                    """, idGenerator.getAsLong(), postId, lookupToken(userId), encryptedOwner(postId, "POST", userId), now, traceId);
        }
        addTopics(postId, topics, now);
        addImages(postId, activeImages, now);
        addEmotions(postId, emotions, now);
        writeAudit(anonymous ? null : userId, roles, "POST_CREATED", "POST", postId);
        events.publishEvent(new ContentCreatedEvent("POST", postId, userId, normalizedContent));
        return findPost(postId);
    }

    public List<CommunityPost> listPosts(String topic, int limit) {
        int bounded = Math.max(1, Math.min(limit, 50));
        if (topic == null || topic.isBlank()) {
            return jdbc.query("""
                    SELECT id, author_id, content, visibility, moderation_status, is_anonymous, published_at,
                        like_count, comment_count, favorite_count FROM post
                     WHERE visibility = 'PUBLIC' AND moderation_status = 'PASSED'
                     ORDER BY published_at DESC, id DESC LIMIT ?
                    """, (rs, row) -> mapPost(rs), bounded).stream().map(this::withDetails).toList();
        }
        String normalized = normalizeTopic(topic);
        return jdbc.query("""
                SELECT p.id, p.author_id, p.content, p.visibility, p.moderation_status, p.is_anonymous, p.published_at,
                    p.like_count, p.comment_count, p.favorite_count
                  FROM post p JOIN post_topic pt ON pt.post_id = p.id JOIN topic t ON t.id = pt.topic_id
                 WHERE p.visibility = 'PUBLIC' AND p.moderation_status = 'PASSED' AND t.normalized_name = ?
                 ORDER BY p.published_at DESC, p.id DESC LIMIT ?
                """, (rs, row) -> mapPost(rs), normalized, bounded).stream().map(this::withDetails).toList();
    }

    public CommunityPost findPost(long postId) {
        CommunityPost post = jdbc.query("""
                SELECT id, author_id, content, visibility, moderation_status, is_anonymous, published_at,
                    like_count, comment_count, favorite_count FROM post
                 WHERE id = ? AND visibility = 'PUBLIC' AND moderation_status = 'PASSED'
                """, (rs, row) -> mapPost(rs), postId).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("post not found"));
        return withDetails(post);
    }

    @Transactional
    public void deletePost(long postId, long userId, Set<String> roles) {
        CommunityPost post = findPostIncludingDeleted(postId);
        if ("DELETED".equals(post.visibility())) return;
        if (!canManage(post, userId, roles)) throw new BusinessException(AuthErrorCode.ACCESS_DENIED, "post owner");
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        jdbc.update("UPDATE post SET visibility = 'DELETED', updated_at = ?, updated_trace_id = ? WHERE id = ? AND visibility <> 'DELETED'",
                Instant.now(), traceId, postId);
        writeAudit(userId, roles, "POST_DELETED", "POST", postId);
    }

    @Transactional
    public CommunityComment createComment(long postId, long userId, String content, boolean anonymous) {
        CommunityPost post = findPost(postId);
        String value = content == null ? "" : content.trim();
        if (value.isBlank() || value.length() > 5000) throw new IllegalArgumentException("comment content length is invalid");
        long id = idGenerator.getAsLong();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO comment (id, post_id, author_id, content, is_anonymous, published_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, postId, anonymous ? null : userId, value, anonymous, now, now, now);
        if (anonymous) {
            String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
            jdbc.update("""
                    INSERT INTO anonymous_identity_link (id, resource_type, resource_id, owner_lookup_token, ciphertext, created_at, created_trace_id)
                    VALUES (?, 'COMMENT', ?, ?, ?, ?, ?)
                    """, idGenerator.getAsLong(), id, lookupToken(userId), encryptedOwner(id, "COMMENT", userId), now, traceId);
        }
        jdbc.update("UPDATE post SET comment_count = comment_count + 1 WHERE id = ?", postId);
        events.publishEvent(new ContentCreatedEvent("COMMENT", id, userId, value));
        return new CommunityComment(id, postId, anonymous ? null : userId, value, anonymous, now);
    }

    public List<CommunityComment> comments(long postId, int limit) {
        findPost(postId);
        int bounded = Math.max(1, Math.min(limit, 50));
        return jdbc.query("""
                SELECT id, post_id, author_id, content, is_anonymous, published_at FROM comment
                 WHERE post_id = ? AND visibility = 'PUBLIC' ORDER BY created_at ASC, id ASC LIMIT ?
                """, (rs, row) -> new CommunityComment(rs.getLong("id"), rs.getLong("post_id"),
                rs.getObject("author_id", Long.class), rs.getString("content"), rs.getBoolean("is_anonymous"),
                rs.getTimestamp("published_at").toInstant()), postId, bounded);
    }

    @Transactional
    public void deleteComment(long commentId, long userId, Set<String> roles) {
        CommunityComment comment = jdbc.query("""
                SELECT id, post_id, author_id, content, is_anonymous, published_at
                  FROM comment WHERE id = ? AND visibility <> 'DELETED'
                """, (rs, row) -> new CommunityComment(rs.getLong("id"), rs.getLong("post_id"),
                rs.getObject("author_id", Long.class), rs.getString("content"), rs.getBoolean("is_anonymous"),
                rs.getTimestamp("published_at").toInstant()), commentId).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("comment not found"));
        boolean owner = !comment.anonymous() && Long.valueOf(userId).equals(comment.authorId());
        boolean anonymousOwner = comment.anonymous() && jdbc.queryForObject("""
                SELECT COUNT(*) FROM anonymous_identity_link
                 WHERE resource_type = 'COMMENT' AND resource_id = ? AND owner_lookup_token = ?
                """, Integer.class, commentId, lookupToken(userId)) == 1;
        if (!(owner || anonymousOwner || roles.contains("ADMIN") || roles.contains("SUPER_ADMIN"))) {
            throw new BusinessException(AuthErrorCode.ACCESS_DENIED, "comment owner");
        }
        int updated = jdbc.update("UPDATE comment SET visibility = 'DELETED', updated_at = ? WHERE id = ? AND visibility <> 'DELETED'",
                Instant.now(), commentId);
        if (updated == 1) jdbc.update("UPDATE post SET comment_count = GREATEST(comment_count - 1, 0) WHERE id = ?",
                comment.postId());
        writeAudit(userId, roles, "COMMENT_DELETED", "COMMENT", commentId);
    }

    @Transactional
    public void setLike(long postId, long userId, boolean liked) {
        findPost(postId);
        if (liked) {
            jdbc.update("INSERT IGNORE INTO post_like (post_id, user_id, created_at) VALUES (?, ?, ?)", postId, userId, Instant.now());
        } else {
            jdbc.update("DELETE FROM post_like WHERE post_id = ? AND user_id = ?", postId, userId);
        }
        syncCounts(postId);
    }

    @Transactional
    public void setFavorite(long postId, long userId, boolean favorite) {
        findPost(postId);
        if (favorite) {
            jdbc.update("INSERT IGNORE INTO post_favorite (post_id, user_id, created_at) VALUES (?, ?, ?)", postId, userId, Instant.now());
        } else {
            jdbc.update("DELETE FROM post_favorite WHERE post_id = ? AND user_id = ?", postId, userId);
        }
        syncCounts(postId);
    }

    @Transactional
    public void setFollow(long followerId, long followedId, boolean followed) {
        if (followerId == followedId) throw new IllegalArgumentException("cannot follow self");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id = ? AND deleted = 0", Integer.class, followedId) != 1) {
            throw new IllegalArgumentException("followed user not found");
        }
        if (followed) jdbc.update("INSERT IGNORE INTO user_follow (follower_id, followed_id, created_at) VALUES (?, ?, ?)", followerId, followedId, Instant.now());
        else jdbc.update("DELETE FROM user_follow WHERE follower_id = ? AND followed_id = ?", followerId, followedId);
    }

    public List<String> searchTopics(String keyword, int limit) {
        String normalized = keyword == null ? "" : normalizeTopic(keyword);
        int bounded = Math.max(1, Math.min(limit, 50));
        return jdbc.queryForList("SELECT display_name FROM topic WHERE normalized_name LIKE ? ORDER BY usage_count DESC, id DESC LIMIT ?",
                String.class, "%" + normalized + "%", bounded);
    }

    private void addTopics(long postId, List<String> topics, Instant now) {
        if (topics == null) return;
        if (topics.size() > 10) throw new IllegalArgumentException("too many topics");
        Set<String> normalizedTopics = new LinkedHashSet<>();
        for (String topic : topics) {
            if (topic == null || topic.isBlank()) continue;
            String normalized = normalizeTopic(topic);
            if (!normalizedTopics.add(normalized)) continue;
            String display = topic.trim();
            long topicId;
            try {
                topicId = idGenerator.getAsLong();
                jdbc.update("INSERT INTO topic (id, normalized_name, display_name, created_at) VALUES (?, ?, ?, ?)", topicId, normalized, display, now);
            } catch (DuplicateKeyException ignored) {
                topicId = jdbc.queryForObject("SELECT id FROM topic WHERE normalized_name = ?", Long.class, normalized);
            }
            jdbc.update("INSERT IGNORE INTO post_topic (post_id, topic_id, created_at) VALUES (?, ?, ?)", postId, topicId, now);
            jdbc.update("UPDATE topic SET usage_count = usage_count + 1 WHERE id = ?", topicId);
        }
    }

    private void addImages(long postId, List<StoredFile> images, Instant now) {
        for (int index = 0; index < images.size(); index++) {
            jdbc.update("INSERT INTO post_image (post_id, file_id, sort_order, created_at) VALUES (?, ?, ?, ?)",
                    postId, images.get(index).id(), index, now);
        }
    }

    private void addEmotions(long postId, List<String> emotions, Instant now) {
        for (int index = 0; index < emotions.size(); index++) {
            Long emotionId = jdbc.query("SELECT id FROM emotion WHERE code = ? AND enabled = 1",
                    (rs, row) -> rs.getLong(1), emotions.get(index)).stream().findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("emotion tag is unavailable"));
            jdbc.update("INSERT INTO post_emotion (post_id, emotion_id, sort_order, created_at) VALUES (?, ?, ?, ?)",
                    postId, emotionId, index, now);
        }
    }

    private List<String> normalizeEmotions(List<String> emotionTags) {
        if (emotionTags == null) return List.of();
        if (emotionTags.size() > 3) throw new IllegalArgumentException("too many emotion tags");
        return emotionTags.stream().filter(tag -> tag != null && !tag.isBlank())
                .map(tag -> tag.trim().toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)).stream().toList();
    }

    private void syncCounts(long postId) {
        jdbc.update("""
                UPDATE post SET like_count = (SELECT COUNT(*) FROM post_like WHERE post_id = ?),
                    favorite_count = (SELECT COUNT(*) FROM post_favorite WHERE post_id = ?), updated_at = ?
                 WHERE id = ?
                """, postId, postId, Instant.now(), postId);
    }

    private boolean canManage(CommunityPost post, long userId, Set<String> roles) {
        return roles.contains("ADMIN") || roles.contains("SUPER_ADMIN")
                || (!post.anonymous() && Long.valueOf(userId).equals(post.authorId()))
                || (post.anonymous() && jdbc.queryForObject("SELECT COUNT(*) FROM anonymous_identity_link WHERE resource_type = 'POST' AND resource_id = ? AND owner_lookup_token = ?",
                Integer.class, post.id(), lookupToken(userId)) == 1);
    }

    private byte[] lookupToken(long userId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(securityProperties.getJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(Long.toString(userId).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot create anonymous owner token", e);
        }
    }

    private byte[] encryptedOwner(long resourceId, String resourceType, long userId) {
        return crypto.packEnvelope(crypto.encrypt(Long.toString(userId).getBytes(StandardCharsets.UTF_8),
                new Aad("anonymous-" + resourceType.toLowerCase(Locale.ROOT) + "-identity", resourceId, "user-id-binding")));
    }

    private void writeAudit(Long actorId, Set<String> roles, String action, String resourceType, long resourceId) {
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        String roleSnapshot = roles.stream().sorted().map(role -> "\"" + role + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]"));
        auditService.writeWithBusinessTransaction(new AuditEvent(traceId, TraceId.generate().value().substring(0, 16), actorId,
                roleSnapshot, action, resourceType, Long.toString(resourceId), AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    private static CommunityPost mapPost(java.sql.ResultSet rs) throws java.sql.SQLException {
        var publishedAt = rs.getTimestamp("published_at");
        return new CommunityPost(rs.getLong("id"), rs.getObject("author_id", Long.class), rs.getString("content"),
                rs.getString("visibility"), rs.getString("moderation_status"), rs.getBoolean("is_anonymous"),
                publishedAt == null ? null : publishedAt.toInstant(), rs.getLong("like_count"), rs.getLong("comment_count"),
                rs.getLong("favorite_count"), List.of(), List.of(), List.of());
    }

    private CommunityPost findPostIncludingDeleted(long postId) {
        return jdbc.query("""
                SELECT id, author_id, content, visibility, moderation_status, is_anonymous, published_at,
                    like_count, comment_count, favorite_count FROM post WHERE id = ?
                """, (rs, row) -> mapPost(rs), postId).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("post not found"));
    }

    private CommunityPost withDetails(CommunityPost post) {
        List<Long> images = jdbc.queryForList("SELECT file_id FROM post_image WHERE post_id = ? ORDER BY sort_order",
                Long.class, post.id());
        List<String> topics = jdbc.queryForList("SELECT t.display_name FROM post_topic pt JOIN topic t ON t.id = pt.topic_id WHERE pt.post_id = ? ORDER BY pt.created_at, pt.topic_id",
                String.class, post.id());
        List<String> emotions = jdbc.queryForList("SELECT e.code FROM post_emotion pe JOIN emotion e ON e.id = pe.emotion_id WHERE pe.post_id = ? ORDER BY pe.sort_order",
                String.class, post.id());
        return new CommunityPost(post.id(), post.authorId(), post.content(), post.visibility(), post.moderationStatus(),
                post.anonymous(), post.publishedAt(), post.likeCount(), post.commentCount(), post.favoriteCount(),
                images, topics, emotions);
    }

    private static String normalizeTopic(String topic) {
        String normalized = topic.trim().toLowerCase(Locale.ROOT);
        if (normalized.isBlank() || normalized.length() > 80) throw new IllegalArgumentException("topic length is invalid");
        return normalized;
    }
}
