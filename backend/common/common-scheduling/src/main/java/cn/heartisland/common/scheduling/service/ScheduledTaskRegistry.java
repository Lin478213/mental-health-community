package cn.heartisland.common.scheduling.service;

import cn.heartisland.common.scheduling.SchedulingErrorCode;
import cn.heartisland.common.scheduling.SchedulingException;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ScheduledTaskRegistry {
    private final Map<String, ScheduledTask> tasks;

    public ScheduledTaskRegistry(Collection<ScheduledTask> tasks) {
        Map<String, ScheduledTask> indexed = new LinkedHashMap<>();
        for (ScheduledTask task : tasks) {
            if (task.taskId() == null || task.taskId().isBlank()) {
                throw new IllegalArgumentException("taskId must not be blank");
            }
            ScheduledTask previous = indexed.putIfAbsent(task.taskId(), task);
            if (previous != null) {
                throw new IllegalStateException("duplicate scheduled task id: " + task.taskId());
            }
        }
        this.tasks = Map.copyOf(indexed);
    }

    public ScheduledTask getRequired(String taskId) {
        ScheduledTask task = tasks.get(taskId);
        if (task == null) {
            throw new SchedulingException(SchedulingErrorCode.TASK_NOT_FOUND, "scheduled task not found: " + taskId);
        }
        return task;
    }

    public List<String> taskIds() {
        return tasks.keySet().stream().sorted().toList();
    }
}
