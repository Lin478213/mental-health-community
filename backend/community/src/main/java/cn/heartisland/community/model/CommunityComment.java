package cn.heartisland.community.model;

import java.time.Instant;

public record CommunityComment(long id, long postId, Long authorId, String content,
                               boolean anonymous, Instant publishedAt) {
}
