package cn.heartisland.common.scheduling.entity;

public record CleanupResult(int deletedCount, String nextCursor, boolean hasMore) {

    public CleanupResult {
        if (deletedCount < 0) {
            throw new IllegalArgumentException("deletedCount must not be negative");
        }
    }
}
