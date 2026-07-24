package cn.heartisland.counseling.service;

import cn.heartisland.common.scheduling.entity.TaskRunContext;
import cn.heartisland.common.scheduling.entity.TaskRunResult;
import cn.heartisland.common.scheduling.service.ScheduledTask;

public class CounselorScheduleGenerationTask implements ScheduledTask {
    private final CounselingService counseling;

    public CounselorScheduleGenerationTask(CounselingService counseling) {
        this.counseling = counseling;
    }

    @Override
    public String taskId() { return "counselor.schedule.generate"; }

    @Override
    public TaskRunResult run(TaskRunContext context) {
        return TaskRunResult.processed(counseling.generateSlots(null, 60));
    }
}
