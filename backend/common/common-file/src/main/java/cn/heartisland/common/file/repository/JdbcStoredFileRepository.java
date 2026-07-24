package cn.heartisland.common.file.repository;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.file.FileErrorCode;
import cn.heartisland.common.file.FileException;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.entity.FileStatus;
import cn.heartisland.common.file.entity.StoredFile;
import cn.heartisland.common.persistence.audit.AuditActorProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;

public class JdbcStoredFileRepository implements StoredFileRepository {

    private final JdbcTemplate jdbc;
    private final TraceContextView traceContext;
    private final AuditActorProvider actorProvider;
    private final Clock clock;

    public JdbcStoredFileRepository(JdbcTemplate jdbc, TraceContextView traceContext,
                                    AuditActorProvider actorProvider, Clock clock) {
        this.jdbc = jdbc;
        this.traceContext = traceContext;
        this.actorProvider = actorProvider;
        this.clock = clock;
    }

    private static final RowMapper<StoredFile> ROW_MAPPER = (rs, rowNum) -> new StoredFile(
            rs.getLong("id"),
            rs.getLong("owner_id"),
            FilePurpose.valueOf(rs.getString("purpose")),
            rs.getString("storage_key"),
            rs.getString("original_name"),
            rs.getString("mime_type"),
            rs.getLong("size_bytes"),
            rs.getString("sha256"),
            FileStatus.valueOf(rs.getString("status")),
            rs.getBoolean("is_encrypted"),
            rs.getString("key_version"),
            rs.getString("content_aad"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(),
            rs.getString("created_trace_id"),
            rs.getString("updated_trace_id")
    );

    @Override
    public StoredFile insertPending(NewStoredFile file) {
        Instant now = clock.instant();
        String traceId = currentTraceId();
        OptionalLong actor = actorProvider.currentActorId();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO stored_file (
                        owner_id, purpose, storage_key, original_name, mime_type, size_bytes,
                        sha256, status, is_encrypted, key_version, content_aad,
                        created_by, updated_by, created_at, updated_at, created_trace_id, updated_trace_id
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, file.ownerId());
            ps.setString(2, file.purpose());
            ps.setString(3, file.storageKey());
            ps.setString(4, file.originalName());
            ps.setString(5, file.mimeType());
            ps.setLong(6, file.sizeBytes());
            ps.setString(7, file.sha256());
            ps.setString(8, file.status().name());
            ps.setBoolean(9, file.encrypted());
            ps.setString(10, file.keyVersion());
            ps.setString(11, file.contentAad());
            if (actor.isPresent()) {
                ps.setLong(12, actor.getAsLong());
                ps.setLong(13, actor.getAsLong());
            } else {
                ps.setObject(12, null);
                ps.setObject(13, null);
            }
            ps.setTimestamp(14, Timestamp.from(now));
            ps.setTimestamp(15, Timestamp.from(now));
            ps.setString(16, traceId);
            ps.setString(17, traceId);
            return ps;
        }, keyHolder);
        Number id = keyHolder.getKey();
        if (id == null) {
            throw new FileException(FileErrorCode.FILE_STORAGE_FAILED, "missing generated file id");
        }
        return findById(id.longValue()).orElseThrow();
    }

    @Override
    public Optional<StoredFile> findById(long id) {
        return jdbc.query("SELECT * FROM stored_file WHERE id = ? AND deleted = 0", ROW_MAPPER, id)
                .stream().findFirst();
    }

    @Override
    public StoredFile activate(long id, String activeStorageKey) {
        int updated = jdbc.update("""
                UPDATE stored_file SET status = 'ACTIVE', storage_key = ?,
                    updated_at = ?, updated_trace_id = ?, version = version + 1
                WHERE id = ? AND status = 'PENDING' AND deleted = 0
                """, activeStorageKey, Timestamp.from(clock.instant()), currentTraceId(), id);
        if (updated != 1) {
            throw new FileException(FileErrorCode.FILE_STATE_CONFLICT, "file is not pending");
        }
        return findById(id).orElseThrow();
    }

    @Override
    public StoredFile markDeleted(long id) {
        int updated = jdbc.update("""
                UPDATE stored_file SET status = 'DELETED', deleted = 1,
                    updated_at = ?, updated_trace_id = ?, version = version + 1
                WHERE id = ? AND deleted = 0
                """, Timestamp.from(clock.instant()), currentTraceId(), id);
        if (updated != 1) {
            throw new FileException(FileErrorCode.FILE_NOT_FOUND, "file not found");
        }
        return findByIdIncludingDeleted(id).orElseThrow();
    }

    @Override
    public int deletePendingOlderThan(Instant cutoff) {
        return jdbc.update("DELETE FROM stored_file WHERE status = 'PENDING' AND created_at <= ?", Timestamp.from(cutoff));
    }

    private Optional<StoredFile> findByIdIncludingDeleted(long id) {
        return jdbc.query("SELECT * FROM stored_file WHERE id = ?", ROW_MAPPER, id).stream().findFirst();
    }

    private String currentTraceId() {
        return traceContext.currentTraceId().map(TraceId::value).orElseGet(() -> TraceId.generate().value());
    }
}
