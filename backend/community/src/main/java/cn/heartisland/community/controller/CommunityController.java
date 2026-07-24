package cn.heartisland.community.controller;

import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.entity.FileUploadRequest;
import cn.heartisland.common.file.entity.StoredFile;
import cn.heartisland.common.file.service.StoredFileService;
import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.community.entity.CommunityComment;
import cn.heartisland.community.entity.CommunityPost;
import cn.heartisland.community.service.CommunityService;
import cn.heartisland.common.web.error.BusinessException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class CommunityController {
    private final CommunityService community;
    private final StoredFileService storedFiles;
    private final TraceContextView traceContext;

    public CommunityController(CommunityService community, StoredFileService storedFiles, TraceContextView traceContext) {
        this.community = community;
        this.storedFiles = storedFiles;
        this.traceContext = traceContext;
    }

    @GetMapping("/posts")
    public ApiResponse<List<PostView>> posts(@RequestParam(required = false) String topic,
                                             @RequestParam(defaultValue = "20") int limit) {
        return success(community.listPosts(topic, limit).stream().map(PostView::from).toList());
    }

    @PostMapping("/posts")
    public ApiResponse<PostView> create(@Valid @RequestBody CreatePostRequest request, Authentication authentication) {
        AuthenticatedUser user = actor(authentication);
        return success(PostView.from(community.createPost(user.userId(), user.roles(), request.content(), request.anonymous(),
                request.topics(), request.imageFileIds(), request.emotionTags())));
    }

    @GetMapping("/posts/{postId}")
    public ApiResponse<PostView> post(@PathVariable long postId) {
        return success(PostView.from(community.findPost(postId)));
    }

    @DeleteMapping("/posts/{postId}")
    public ResponseEntity<Void> delete(@PathVariable long postId, Authentication authentication) {
        AuthenticatedUser user = actor(authentication);
        community.deletePost(postId, user.userId(), user.roles());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/posts/{postId}/comments")
    public ApiResponse<List<CommentView>> comments(@PathVariable long postId,
                                                    @RequestParam(defaultValue = "50") int limit) {
        return success(community.comments(postId, limit).stream().map(CommentView::from).toList());
    }

    @PostMapping("/posts/{postId}/comments")
    public ApiResponse<CommentView> comment(@PathVariable long postId, @Valid @RequestBody CreateCommentRequest request,
                                            Authentication authentication) {
        AuthenticatedUser user = actor(authentication);
        return success(CommentView.from(community.createComment(postId, user.userId(), request.content(), request.anonymous())));
    }

    @DeleteMapping("/comments/{commentId}")
    public ResponseEntity<Void> deleteComment(@PathVariable long commentId, Authentication authentication) {
        AuthenticatedUser user = actor(authentication);
        community.deleteComment(commentId, user.userId(), user.roles());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/files/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<FileView> uploadImage(@RequestPart("file") MultipartFile file, Authentication authentication)
            throws java.io.IOException {
        AuthenticatedUser user = actor(authentication);
        if (file.isEmpty() || file.getOriginalFilename() == null || file.getContentType() == null) {
            throw new IllegalArgumentException("image file is incomplete");
        }
        StoredFile stored = storedFiles.uploadTemporary(new FileUploadRequest(user.userId(), FilePurpose.POST_IMAGE,
                file.getOriginalFilename(), file.getContentType(), file.getBytes()));
        return success(FileView.from(stored));
    }

    @PutMapping("/posts/{postId}/like")
    public ResponseEntity<Void> like(@PathVariable long postId, Authentication authentication) {
        community.setLike(postId, actor(authentication).userId(), true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/posts/{postId}/like")
    public ResponseEntity<Void> unlike(@PathVariable long postId, Authentication authentication) {
        community.setLike(postId, actor(authentication).userId(), false);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/posts/{postId}/favorite")
    public ResponseEntity<Void> favorite(@PathVariable long postId, Authentication authentication) {
        community.setFavorite(postId, actor(authentication).userId(), true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/posts/{postId}/favorite")
    public ResponseEntity<Void> unfavorite(@PathVariable long postId, Authentication authentication) {
        community.setFavorite(postId, actor(authentication).userId(), false);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{userId}/follow")
    public ResponseEntity<Void> follow(@PathVariable long userId, Authentication authentication) {
        community.setFollow(actor(authentication).userId(), userId, true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/users/{userId}/follow")
    public ResponseEntity<Void> unfollow(@PathVariable long userId, Authentication authentication) {
        community.setFollow(actor(authentication).userId(), userId, false);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/topics")
    public ApiResponse<List<String>> topics(@RequestParam(required = false) String keyword,
                                            @RequestParam(defaultValue = "20") int limit) {
        return success(community.searchTopics(keyword, limit));
    }

    private AuthenticatedUser actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(AuthErrorCode.UNAUTHENTICATED, "community endpoint without principal");
        }
        return user;
    }

    private <T> ApiResponse<T> success(T data) {
        return ApiResponse.success(data, traceContext.currentTraceId().orElseGet(TraceId::generate));
    }

    public record CreatePostRequest(@NotBlank @Size(max = 10000) String content, boolean anonymous,
                                    List<@Size(max = 80) String> topics, List<String> emotionTags,
                                    List<Long> imageFileIds) { }
    public record CreateCommentRequest(@NotBlank @Size(max = 5000) String content, boolean anonymous) { }
    public record PostView(String id, String authorId, String content, String visibility, String moderationStatus,
                           boolean anonymous, String publishedAt, long likeCount, long commentCount, long favoriteCount,
                           List<String> imageFileIds, List<String> topics, List<String> emotionTags) {
        static PostView from(CommunityPost post) {
            return new PostView(Long.toString(post.id()), post.authorId() == null ? null : Long.toString(post.authorId()),
                    post.content(), post.visibility(), post.moderationStatus(), post.anonymous(),
                    post.publishedAt() == null ? null : post.publishedAt().toString(), post.likeCount(), post.commentCount(), post.favoriteCount(),
                    post.imageFileIds().stream().map(id -> Long.toString(id)).toList(), post.topics(), post.emotionTags());
        }
    }
    public record FileView(String id, String purpose, String mimeType, long size, String status) {
        static FileView from(StoredFile file) {
            return new FileView(Long.toString(file.id()), file.purpose().name(), file.mimeType(), file.sizeBytes(), file.status().name());
        }
    }
    public record CommentView(String id, String postId, String authorId, String content, boolean anonymous, String publishedAt) {
        static CommentView from(CommunityComment comment) {
            return new CommentView(Long.toString(comment.id()), Long.toString(comment.postId()),
                    comment.authorId() == null ? null : Long.toString(comment.authorId()), comment.content(), comment.anonymous(), comment.publishedAt().toString());
        }
    }
}
