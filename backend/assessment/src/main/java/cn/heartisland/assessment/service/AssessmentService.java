package cn.heartisland.assessment.service;

import cn.heartisland.assessment.AssessmentErrorCode;
import cn.heartisland.assessment.AssessmentException;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.redis.ratelimit.RateLimitReason;
import cn.heartisland.common.redis.ratelimit.RateLimitResult;
import cn.heartisland.common.redis.ratelimit.RateLimiter;
import cn.heartisland.common.security.auth.AuthenticatedUser;
import cn.heartisland.common.web.error.RateLimitedException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

public class AssessmentService {
    private static final int MAX_HISTORY = 50;
    private static final TypeReference<Map<String, Integer>> ANSWER_TYPE = new TypeReference<>() { };

    private final JdbcTemplate jdbc;
    private final LongSupplier ids;
    private final ScaleCatalog catalog;
    private final EnvelopeCryptoService crypto;
    private final ObjectMapper objectMapper;
    private final InterpretationClient interpretationClient;
    private final RateLimiter rateLimiter;
    private final TransactionalAuditService auditService;
    private final TraceContextView traceContext;
    private final TransactionTemplate transactions;

    public AssessmentService(JdbcTemplate jdbc, LongSupplier ids, ScaleCatalog catalog,
                             EnvelopeCryptoService crypto, ObjectMapper objectMapper,
                             InterpretationClient interpretationClient, RateLimiter rateLimiter,
                             TransactionalAuditService auditService, TraceContextView traceContext,
                             TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.catalog = catalog;
        this.crypto = crypto;
        this.objectMapper = objectMapper;
        this.interpretationClient = interpretationClient;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
        this.traceContext = traceContext;
        this.transactions = transactions;
    }

    public List<ScaleCatalog.ScaleDefinition> scales() {
        return catalog.all();
    }

    public ScaleCatalog.ScaleDefinition scale(String code) {
        return catalog.require(code, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = DuplicateKeyException.class)
    public ResultView submit(AuthenticatedUser actor, String scaleCode, String scaleVersion,
                             Map<String, Integer> answers, String idempotencyKey) {
        String key = normalizeIdempotencyKey(idempotencyKey);
        IdempotentSubmission existing = findByIdempotency(actor.userId(), key);
        if (existing != null) return replay(existing, actor.userId(), scaleCode, scaleVersion, answers);
        enforceRateLimit("assessment:submit:" + actor.userId(), 10, Duration.ofHours(1));

        ScaleCatalog.ScaleDefinition scale = catalog.require(scaleCode, scaleVersion);
        ScaleCatalog.ScoringResult score = catalog.score(scale.code(), scale.version(), answers);
        long id = ids.getAsLong();
        Instant now = Instant.now();
        String traceId = traceId();
        byte[] encryptedAnswers = encryptAnswers(id, answers);
        try {
            jdbc.update("""
                    INSERT INTO assessment_submission
                        (id, user_id, scale_code, scale_version, scoring_version, answers_ciphertext,
                         raw_score, standardized_score, severity_code, severity_label, risk_level, risk_message,
                         interpretation_status, idempotency_key, created_at, updated_at, created_trace_id, updated_trace_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?)
                    """, id, actor.userId(), scale.code(), scale.version(), scale.scoringVersion(), encryptedAnswers,
                    score.rawScore(), score.standardizedScore(), score.severityCode(), score.severityLabel(),
                    score.riskLevel(), score.riskMessage(), key, now, now, traceId, traceId);
        } catch (DuplicateKeyException ex) {
            IdempotentSubmission concurrent = findByIdempotency(actor.userId(), key);
            if (concurrent != null) return replay(concurrent, actor.userId(), scaleCode, scaleVersion, answers);
            throw ex;
        }
        writeAudit(actor, "ASSESSMENT_SUBMITTED", id);
        return requireResult(id, actor.userId());
    }

    public ResultView interpret(long resultId, AuthenticatedUser actor) {
        ResultView current = requireResult(resultId, actor.userId());
        if ("READY".equals(current.interpretationStatus())) return current;
        if (!claimInterpretation(resultId, actor.userId())) return requireResult(resultId, actor.userId());
        String restoreStatus = "INTERPRETING".equals(current.interpretationStatus())
                ? "FAILED" : current.interpretationStatus();
        if (!"HIGH".equals(current.riskLevel())) {
            try {
                enforceRateLimit("assessment:interpret:" + actor.userId() + ":" + resultId, 3, Duration.ofDays(1));
                enforceRateLimit("assessment:interpret:user:" + actor.userId(), 20, Duration.ofDays(1));
            } catch (RuntimeException ex) {
                restoreInterpretationStatus(resultId, actor.userId(), restoreStatus);
                throw ex;
            }
        }
        InterpretationClient.InterpretationRequest request = new InterpretationClient.InterpretationRequest(
                current.scaleCode(), current.scaleVersion(), current.rawScore(), current.standardizedScore(),
                current.severityCode(), current.severityLabel(), current.riskLevel(), "zh-CN");
        InterpretationClient.InterpretationOutcome outcome = interpretationClient.interpret(request);
        byte[] encrypted = encryptInterpretation(resultId, outcome.content());
        Instant now = Instant.now();
        String traceId = traceId();
        transactions.executeWithoutResult(status -> {
            int finalized = jdbc.update("""
                    UPDATE assessment_submission
                       SET interpretation_status = ?, interpretation_ciphertext = ?, interpretation_model = ?,
                           prompt_version = ?, updated_at = ?, updated_trace_id = ?
                     WHERE id = ? AND user_id = ? AND deleted_at IS NULL AND interpretation_status = 'INTERPRETING'
                    """, outcome.status(), encrypted, outcome.model(), outcome.promptVersion(), now, traceId,
                    resultId, actor.userId());
            if (finalized != 1) throw new AssessmentException(AssessmentErrorCode.RESULT_NOT_FOUND, "result");
            jdbc.update("""
                    INSERT INTO assessment_ai_call
                        (id, submission_id, provider, model, prompt_version, status, latency_ms,
                         prompt_tokens, completion_tokens, error_code, created_at, created_trace_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, ids.getAsLong(), resultId, outcome.provider(), outcome.model(), outcome.promptVersion(),
                    outcome.status(), outcome.latencyMs(), outcome.promptTokens(), outcome.completionTokens(),
                    outcome.errorCode(), now, traceId);
            writeAudit(actor, "ASSESSMENT_INTERPRETED", resultId);
        });
        return requireResult(resultId, actor.userId());
    }

    private boolean claimInterpretation(long resultId, long userId) {
        return jdbc.update("""
                UPDATE assessment_submission
                   SET interpretation_status = 'INTERPRETING', updated_at = UTC_TIMESTAMP(6), updated_trace_id = ?
                 WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                   AND (interpretation_status IN ('PENDING', 'FALLBACK', 'FAILED')
                        OR (interpretation_status = 'INTERPRETING'
                            AND updated_at < UTC_TIMESTAMP(6) - INTERVAL 1 MINUTE))
                """, traceId(), resultId, userId) == 1;
    }

    private void restoreInterpretationStatus(long resultId, long userId, String status) {
        jdbc.update("""
                UPDATE assessment_submission
                   SET interpretation_status = ?, updated_at = UTC_TIMESTAMP(6), updated_trace_id = ?
                 WHERE id = ? AND user_id = ? AND deleted_at IS NULL AND interpretation_status = 'INTERPRETING'
                """, status, traceId(), resultId, userId);
    }

    public ResultView result(long resultId, AuthenticatedUser actor) {
        return requireResult(resultId, actor.userId());
    }

    public List<ResultSummaryView> history(AuthenticatedUser actor, int limit) {
        int bounded = Math.max(1, Math.min(limit, MAX_HISTORY));
        return jdbc.query("""
                SELECT id, scale_code, scale_version, scoring_version, raw_score, standardized_score,
                       severity_code, severity_label, risk_level, interpretation_status, created_at
                  FROM assessment_submission
                 WHERE user_id = ? AND deleted_at IS NULL
                 ORDER BY created_at DESC, id DESC LIMIT ?
                """, (rs, row) -> new ResultSummaryView(Long.toString(rs.getLong("id")),
                    rs.getString("scale_code"), rs.getString("scale_version"), rs.getString("scoring_version"),
                    rs.getInt("raw_score"), rs.getObject("standardized_score", Integer.class),
                    rs.getString("severity_code"), rs.getString("severity_label"), rs.getString("risk_level"),
                    rs.getString("interpretation_status"), rs.getTimestamp("created_at").toInstant()),
                actor.userId(), bounded);
    }

    @Transactional
    public void delete(long resultId, AuthenticatedUser actor) {
        int updated = jdbc.update("""
                UPDATE assessment_submission
                   SET answers_ciphertext = NULL, interpretation_ciphertext = NULL, deleted_at = UTC_TIMESTAMP(6),
                       updated_at = UTC_TIMESTAMP(6), updated_trace_id = ?
                 WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                """, traceId(), resultId, actor.userId());
        if (updated != 1) throw new AssessmentException(AssessmentErrorCode.RESULT_NOT_FOUND, "result");
        writeAudit(actor, "ASSESSMENT_DELETED", resultId);
    }

    private ResultView requireResult(long resultId, long userId) {
        return jdbc.query("""
                SELECT id, user_id, scale_code, scale_version, scoring_version, answers_ciphertext,
                       raw_score, standardized_score, severity_code, severity_label, risk_level, risk_message,
                       interpretation_status, interpretation_ciphertext, interpretation_model, prompt_version, created_at
                  FROM assessment_submission
                 WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                """, (rs, row) -> mapResult(rs), resultId, userId).stream().findFirst()
                .orElseThrow(() -> new AssessmentException(AssessmentErrorCode.RESULT_NOT_FOUND, "result"));
    }

    private IdempotentSubmission findByIdempotency(long userId, String key) {
        return jdbc.query("""
                SELECT id, scale_code, scale_version, answers_ciphertext, deleted_at
                  FROM assessment_submission
                 WHERE user_id = ? AND idempotency_key = ?
                """, (rs, row) -> {
                    long id = rs.getLong("id");
                    byte[] ciphertext = rs.getBytes("answers_ciphertext");
                    return new IdempotentSubmission(id, rs.getString("scale_code"), rs.getString("scale_version"),
                            ciphertext == null ? Map.of() : decryptAnswers(id, ciphertext),
                            rs.getTimestamp("deleted_at") != null);
                }, userId, key).stream().findFirst().orElse(null);
    }

    private ResultView replay(IdempotentSubmission existing, long userId, String scaleCode,
                              String scaleVersion, Map<String, Integer> answers) {
        ScaleCatalog.ScaleDefinition requestedScale = catalog.require(scaleCode, scaleVersion);
        catalog.score(requestedScale.code(), requestedScale.version(), answers);
        if (existing.deleted() || !existing.scaleCode().equals(requestedScale.code())
                || !existing.scaleVersion().equals(requestedScale.version())
                || !existing.answers().equals(answers)) {
            throw new AssessmentException(AssessmentErrorCode.IDEMPOTENCY_CONFLICT, "idempotency key reuse");
        }
        return requireResult(existing.id(), userId);
    }

    private ResultView mapResult(java.sql.ResultSet rs) throws java.sql.SQLException {
        long id = rs.getLong("id");
        byte[] answerCiphertext = rs.getBytes("answers_ciphertext");
        Map<String, Integer> answers = answerCiphertext == null ? Map.of() : decryptAnswers(id, answerCiphertext);
        byte[] interpretationCiphertext = rs.getBytes("interpretation_ciphertext");
        InterpretationClient.InterpretationContent interpretation = interpretationCiphertext == null
                ? null : decryptInterpretation(id, interpretationCiphertext);
        return new ResultView(Long.toString(id), rs.getString("scale_code"), rs.getString("scale_version"),
                rs.getString("scoring_version"), answers, rs.getInt("raw_score"),
                rs.getObject("standardized_score", Integer.class), rs.getString("severity_code"),
                rs.getString("severity_label"), rs.getString("risk_level"), rs.getString("risk_message"),
                rs.getString("interpretation_status"), interpretation, rs.getString("interpretation_model"),
                rs.getString("prompt_version"), rs.getTimestamp("created_at").toInstant());
    }

    private byte[] encryptAnswers(long resultId, Map<String, Integer> answers) {
        try {
            byte[] plain = objectMapper.writeValueAsBytes(answers);
            return crypto.packEnvelope(crypto.encrypt(plain, new Aad("assessment-submission", resultId, "answers")));
        } catch (Exception ex) {
            throw new IllegalStateException("cannot encrypt assessment answers", ex);
        }
    }

    private Map<String, Integer> decryptAnswers(long resultId, byte[] ciphertext) {
        try {
            byte[] plain = crypto.decryptPacked(ciphertext, new Aad("assessment-submission", resultId, "answers"));
            return objectMapper.readValue(plain, ANSWER_TYPE);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot decrypt assessment answers", ex);
        }
    }

    private byte[] encryptInterpretation(long resultId, InterpretationClient.InterpretationContent content) {
        try {
            byte[] plain = objectMapper.writeValueAsBytes(content);
            return crypto.packEnvelope(crypto.encrypt(plain, new Aad("assessment-submission", resultId, "interpretation")));
        } catch (Exception ex) {
            throw new IllegalStateException("cannot encrypt assessment interpretation", ex);
        }
    }

    private InterpretationClient.InterpretationContent decryptInterpretation(long resultId, byte[] ciphertext) {
        try {
            byte[] plain = crypto.decryptPacked(ciphertext, new Aad("assessment-submission", resultId, "interpretation"));
            return objectMapper.readValue(plain, InterpretationClient.InterpretationContent.class);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot decrypt assessment interpretation", ex);
        }
    }

    private void enforceRateLimit(String key, int limit, Duration window) {
        RateLimitResult result = rateLimiter.tryAcquire(key, limit, window);
        if (result.allowed()) return;
        if (result.reason() == RateLimitReason.FALLBACK_UNAVAILABLE) {
            throw new AssessmentException(AssessmentErrorCode.LIMITER_UNAVAILABLE, "limiter unavailable");
        }
        throw new RateLimitedException(AssessmentErrorCode.RATE_LIMITED, Math.max(1, result.retryAfterSeconds()));
    }

    private static String normalizeIdempotencyKey(String value) {
        String key = value == null ? "" : value.trim();
        if (key.length() < 8 || key.length() > 100 || !key.matches("[A-Za-z0-9._:-]+")) {
            throw new AssessmentException(AssessmentErrorCode.INVALID_REQUEST, "idempotency key");
        }
        return key;
    }

    private void writeAudit(AuthenticatedUser actor, String action, long resultId) {
        String traceId = traceId();
        String roleSnapshot = actor.roles().stream().sorted().map(role -> "\"" + role + "\"")
                .collect(Collectors.joining(",", "[", "]"));
        auditService.writeWithBusinessTransaction(new AuditEvent(traceId, TraceId.generate().value().substring(0, 16),
                actor.userId(), roleSnapshot, action, "ASSESSMENT_RESULT", Long.toString(resultId),
                AuditResult.SUCCESS, null, 0L, Instant.now()));
    }

    private String traceId() {
        return traceContext.currentTraceId().orElseGet(TraceId::generate).value();
    }

    public record ResultView(String id, String scaleCode, String scaleVersion, String scoringVersion,
                             Map<String, Integer> answers, int rawScore, Integer standardizedScore,
                             String severityCode, String severityLabel, String riskLevel, String riskMessage,
                             String interpretationStatus, InterpretationClient.InterpretationContent interpretation,
                             String interpretationModel, String promptVersion, Instant completedAt) { }
    public record ResultSummaryView(String id, String scaleCode, String scaleVersion, String scoringVersion,
                                    int rawScore, Integer standardizedScore, String severityCode,
                                    String severityLabel, String riskLevel, String interpretationStatus,
                                    Instant completedAt) { }
    private record IdempotentSubmission(long id, String scaleCode, String scaleVersion,
                                        Map<String, Integer> answers, boolean deleted) { }
}
