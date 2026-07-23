package cn.heartisland.common.core.event;

/** Internal transaction event used by moderation; it is never serialized to clients. */
public record ContentCreatedEvent(String resourceType, long resourceId, long actorId, String content) {
}
