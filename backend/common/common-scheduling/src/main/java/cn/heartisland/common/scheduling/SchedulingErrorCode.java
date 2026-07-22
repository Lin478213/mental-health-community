package cn.heartisland.common.scheduling;

import cn.heartisland.common.core.error.ErrorCode;

public enum SchedulingErrorCode implements ErrorCode {
    TASK_NOT_FOUND("SCHED-404-001", "任务不存在"),
    TASK_ALREADY_RUNNING("SCHED-409-001", "任务正在运行"),
    TASK_EXECUTION_FAILED("SCHED-500-001", "任务执行失败"),
    OUTBOX_PUBLISH_FAILED("SCHED-500-002", "Outbox 事件分发失败");

    private final String code;
    private final String message;

    SchedulingErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String message() {
        return message;
    }
}
