package cn.heartisland.user.repository;

import cn.heartisland.user.entity.VolunteerApplication;
import cn.heartisland.user.entity.VolunteerApplicationStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public class JdbcVolunteerApplicationRepository implements VolunteerApplicationRepository {
    private static final String SELECT = """
            SELECT id, applicant_id, statement, status, reviewer_id, review_note, reviewed_at, created_at, updated_at
              FROM volunteer_application WHERE id = ?
            """;
    private final JdbcTemplate jdbc;

    public JdbcVolunteerApplicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<VolunteerApplication> findById(long applicationId) {
        return jdbc.query(SELECT, (rs, rowNum) -> map(rs), applicationId).stream().findFirst();
    }

    @Override
    public Optional<VolunteerApplication> findActiveByApplicant(long applicantId) {
        List<VolunteerApplication> rows = jdbc.query(SELECT.replace("id = ?", "applicant_id = ? AND status IN ('PENDING', 'NEEDS_INFO')"),
                (rs, rowNum) -> map(rs), applicantId);
        return rows.stream().findFirst();
    }

    @Override
    public void insert(long id, long applicantId, String statement) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO volunteer_application
                    (id, applicant_id, statement, status, created_at, updated_at)
                VALUES (?, ?, ?, 'PENDING', ?, ?)
                """, id, applicantId, statement, now, now);
    }

    @Override
    public boolean updateStatementFromNeedsInfo(long applicationId, long applicantId, String statement) {
        return jdbc.update("""
                UPDATE volunteer_application SET statement = ?, status = 'PENDING', reviewer_id = NULL,
                    review_note = NULL, reviewed_at = NULL, updated_at = ?
                 WHERE id = ? AND applicant_id = ? AND status = 'NEEDS_INFO'
                """, statement, Instant.now(), applicationId, applicantId) == 1;
    }

    @Override
    public boolean transition(long applicationId, VolunteerApplicationStatus expected, VolunteerApplicationStatus next,
                              long reviewerId, String reviewNote) {
        return jdbc.update("""
                UPDATE volunteer_application SET status = ?, reviewer_id = ?, review_note = ?, reviewed_at = ?, updated_at = ?
                 WHERE id = ? AND status = ?
                """, next.name(), reviewerId, reviewNote, Instant.now(), Instant.now(), applicationId, expected.name()) == 1;
    }

    private static VolunteerApplication map(ResultSet rs) throws java.sql.SQLException {
        var reviewedAt = rs.getTimestamp("reviewed_at");
        return new VolunteerApplication(rs.getLong("id"), rs.getLong("applicant_id"), rs.getString("statement"),
                VolunteerApplicationStatus.valueOf(rs.getString("status")), rs.getObject("reviewer_id", Long.class),
                rs.getString("review_note"), reviewedAt == null ? null : reviewedAt.toInstant(),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }
}
