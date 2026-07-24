package cn.heartisland.community.entity;

import java.time.Instant;
import java.util.List;

public record CommunityPost(long id, Long authorId, String content, String visibility,
                            String moderationStatus, boolean anonymous, Instant publishedAt,
                            long likeCount, long commentCount, long favoriteCount,
                            List<Long> imageFileIds, List<String> topics, List<String> emotionTags) {
    public CommunityPost {
        imageFileIds = List.copyOf(imageFileIds == null ? List.of() : imageFileIds);
        topics = List.copyOf(topics == null ? List.of() : topics);
        emotionTags = List.copyOf(emotionTags == null ? List.of() : emotionTags);
    }
}
