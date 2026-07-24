package cn.heartisland.common.scheduling.entity;

public record TaskRunResult(int processedCount, String message) {

    public TaskRunResult {
        if (processedCount < 0) {
            throw new IllegalArgumentException("processedCount must not be negative");
        }
    }

    public static TaskRunResult processed(int processedCount) {
        return new TaskRunResult(processedCount, null);
    }
}
