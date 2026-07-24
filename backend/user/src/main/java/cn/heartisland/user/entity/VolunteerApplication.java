package cn.heartisland.user.entity;

import java.time.Instant;

public record VolunteerApplication(long id, long applicantId, String statement,
                                   VolunteerApplicationStatus status, Long reviewerId,
                                   String reviewNote, Instant reviewedAt,
                                   Instant createdAt, Instant updatedAt) {
    public boolean active() {
        return status == VolunteerApplicationStatus.PENDING || status == VolunteerApplicationStatus.NEEDS_INFO;
    }
}
