package cn.heartisland.user.repository;

import cn.heartisland.user.entity.VolunteerApplication;
import cn.heartisland.user.entity.VolunteerApplicationStatus;

import java.util.Optional;

public interface VolunteerApplicationRepository {
    Optional<VolunteerApplication> findById(long applicationId);
    Optional<VolunteerApplication> findActiveByApplicant(long applicantId);
    void insert(long id, long applicantId, String statement);
    boolean updateStatementFromNeedsInfo(long applicationId, long applicantId, String statement);
    boolean transition(long applicationId, VolunteerApplicationStatus expected, VolunteerApplicationStatus next,
                       long reviewerId, String reviewNote);
}
