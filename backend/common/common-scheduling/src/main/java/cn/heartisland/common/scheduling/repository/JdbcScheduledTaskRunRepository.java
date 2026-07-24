package cn.heartisland.common.scheduling.repository;

import cn.heartisland.common.scheduling.entity.TaskRunRecord;
import cn.heartisland.common.scheduling.entity.TaskRunStatus;
import cn.heartisland.common.scheduling.entity.TaskTriggerType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

public class JdbcScheduledTaskRunRepository implements ScheduledTaskRunRepository {
    private final JdbcTemplate jdbc;

    public JdbcScheduledTaskRunRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<TaskRunRecord> ROW_MAPPER = (rs, rowNum) -> new TaskRunRecord(
            rs.getString("run_id"),
            rs.getString("task_id"),
            TaskTriggerType.valueOf(rs.getString("trigger_type")),
            TaskRunStatus.valueOf(rs.getString("status")),
            rs.getInt("attempts"),
            rs.getInt("max_attempts"),
            rs.getInt("processed_count"),
            rs.getString("lock_key"),
            rs.getString("lock_owner"),
            rs.getString("trace_id"),
            rs.getString("last_error_code"),
            rs.getString("last_error_message"),
            readInstant(rs, "started_at"),
            readInstant(rs, "finished_at")
    );

    @Override
    public TaskRunRecord insertRunning(String runId, String taskId, TaskTriggerType triggerType,
                                       int maxAttempts, String lockKey, String lockOwner,
                                       String traceId, Instant startedAt) {
        jdbc.update("""
                INSERT INTO scheduled_task_run (
                    run_id, task_id, trigger_type, status, attempts, max_attempts,
                    lock_key, lock_owner, trace_id, started_at
                ) VALUES (?, ?, ?, 'RUNNING', 0, ?, ?, ?, ?, ?)
                """, runId, taskId, triggerType.name(), maxAttempts, lockKey, lockOwner, traceId, Timestamp.from(startedAt));
        return findById(runId).orElseThrow();
    }

    @Override
    public TaskRunRecord insertSkippedLocked(String runId, String taskId, TaskTriggerType triggerType,
                                             String lockKey, String traceId, Instant startedAt) {
        jdbc.update("""
                INSERT INTO scheduled_task_run (
                    run_id, task_id, trigger_type, status, attempts, max_attempts,
                    lock_key, trace_id, started_at, finished_at
                ) VALUES (?, ?, ?, 'SKIPPED_LOCKED', 0, 0, ?, ?, ?, UTC_TIMESTAMP(6))
                """, runId, taskId, triggerType.name(), lockKey, traceId, Timestamp.from(startedAt));
        return findById(runId).orElseThrow();
    }

    @Override
    public TaskRunRecord markFinished(String runId, TaskRunStatus status, int attempts,
                                      int processedCount, String errorCode, String errorMessage) {
        jdbc.update("""
                UPDATE scheduled_task_run SET
                    status = ?, attempts = ?, processed_count = ?,
                    last_error_code = ?, last_error_message = ?, finished_at = UTC_TIMESTAMP(6)
                WHERE run_id = ?
                """, status.name(), attempts, processedCount, errorCode, trim(errorMessage), runId);
        return findById(runId).orElseThrow();
    }

    @Override
    public Optional<TaskRunRecord> findById(String runId) {
        return jdbc.query("SELECT * FROM scheduled_task_run WHERE run_id = ?", ROW_MAPPER, runId)
                .stream().findFirst();
    }

    private static String trim(String value) {
        if (value == null || value.length() <= 500) {
            return value;
        }
        return value.substring(0, 500);
    }

    private static Instant readInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
