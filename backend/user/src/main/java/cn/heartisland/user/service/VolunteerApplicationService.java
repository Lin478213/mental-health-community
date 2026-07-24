package cn.heartisland.user.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.user.UserErrorCode;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.VolunteerApplication;
import cn.heartisland.user.entity.VolunteerApplicationStatus;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.repository.VolunteerApplicationRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

public class VolunteerApplicationService {
    private final VolunteerApplicationRepository applications;
    private final UserRepository users;
    private final LongSupplier idGenerator;
    private final TransactionalAuditService auditService;
    private final TraceContextView traceContext;

    public VolunteerApplicationService(VolunteerApplicationRepository applications, UserRepository users,
                                       LongSupplier idGenerator, TransactionalAuditService auditService,
                                       TraceContextView traceContext) {
        this.applications = applications;
        this.users = users;
        this.idGenerator = idGenerator;
        this.auditService = auditService;
        this.traceContext = traceContext;
    }

    public VolunteerApplication getForApplicant(long applicantId) {
        return applications.findActiveByApplicant(applicantId).orElseThrow(() ->
                new UserException(UserErrorCode.VOLUNTEER_APPLICATION_NOT_FOUND, "active application"));
    }

    @Transactional(noRollbackFor = DataIntegrityViolationException.class)
    public VolunteerApplication submit(long applicantId, String statement) {
        String normalized = validateStatement(statement);
        VolunteerApplication active = applications.findActiveByApplicant(applicantId).orElse(null);
        if (active != null) {
            if (active.status() == VolunteerApplicationStatus.NEEDS_INFO) {
                applications.updateStatementFromNeedsInfo(active.id(), applicantId, normalized);
                return applications.findById(active.id()).orElseThrow();
            }
            return active;
        }
        try {
            applications.insert(idGenerator.getAsLong(), applicantId, normalized);
        } catch (DataIntegrityViolationException duplicate) {
            return applications.findActiveByApplicant(applicantId).orElseThrow(() ->
                    new UserException(UserErrorCode.VOLUNTEER_APPLICATION_CONFLICT, "concurrent application"));
        }
        return applications.findActiveByApplicant(applicantId).orElseThrow(() ->
                new IllegalStateException("created application was not found"));
    }

    @Transactional
    public VolunteerApplication review(long applicationId, long reviewerId, Set<String> reviewerRoles,
                                       ReviewAction action, String reviewNote) {
        VolunteerApplication current = applications.findById(applicationId).orElseThrow(() ->
                new UserException(UserErrorCode.VOLUNTEER_APPLICATION_NOT_FOUND, "application id"));
        String note = validateReviewNote(reviewNote);
        VolunteerApplicationStatus target = action.status;
        if (current.status() == target && current.status().isFinal()) {
            return current;
        }
        if (!current.status().active()) {
            throw new UserException(UserErrorCode.VOLUNTEER_APPLICATION_CONFLICT, "application is already finalized");
        }
        if (!applications.transition(applicationId, current.status(), target, reviewerId, note)) {
            throw new UserException(UserErrorCode.VOLUNTEER_APPLICATION_CONFLICT, "application changed concurrently");
        }
        if (target == VolunteerApplicationStatus.APPROVED) {
            users.grantRoleIfAbsent(current.applicantId(), HeartIslandRoles.VOLUNTEER, reviewerId);
        }
        VolunteerApplication updated = applications.findById(applicationId).orElseThrow();
        writeAudit(reviewerId, reviewerRoles, "VOLUNTEER_APPLICATION_" + target.name(), applicationId);
        return updated;
    }

    private void writeAudit(long actorId, Set<String> roles, String action, long applicationId) {
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        String roleSnapshot = roles.stream().sorted().map(role -> "\"" + role + "\"")
                .collect(Collectors.joining(",", "[", "]"));
        auditService.writeWithBusinessTransaction(new AuditEvent(traceId, TraceId.generate().value().substring(0, 16),
                actorId, roleSnapshot, action, "VOLUNTEER_APPLICATION", Long.toString(applicationId),
                AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    private static String validateStatement(String statement) {
        if (statement == null || statement.isBlank() || statement.trim().length() > 5000) {
            throw new UserException(UserErrorCode.VOLUNTEER_APPLICATION_INVALID, "statement length");
        }
        return statement.trim();
    }

    private static String validateReviewNote(String note) {
        if (note == null || note.isBlank() || note.trim().length() > 1000) {
            throw new UserException(UserErrorCode.VOLUNTEER_APPLICATION_INVALID, "review note length");
        }
        return note.trim();
    }

    public enum ReviewAction {
        APPROVE(VolunteerApplicationStatus.APPROVED),
        REJECT(VolunteerApplicationStatus.REJECTED),
        NEEDS_INFO(VolunteerApplicationStatus.NEEDS_INFO);

        private final VolunteerApplicationStatus status;

        ReviewAction(VolunteerApplicationStatus status) {
            this.status = status;
        }
    }
}
