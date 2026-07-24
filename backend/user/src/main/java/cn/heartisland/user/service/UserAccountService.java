package cn.heartisland.user.service;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.log.audit.AuditEvent;
import cn.heartisland.common.log.audit.AuditResult;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.bootstrap.BootstrapSuperAdmin;
import cn.heartisland.common.security.bootstrap.SuperAdminBootstrapProbe;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.HeartIslandRoles;
import cn.heartisland.user.UserErrorCode;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.AccountStatus;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.service.RefreshSessionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Set;
import java.time.Duration;
import java.time.Instant;
import java.security.SecureRandom;
import java.util.function.LongSupplier;

public class UserAccountService {
    private static final Duration TEMPORARY_PASSWORD_TTL = Duration.ofHours(24);
    private static final char[] TEMPORARY_PASSWORD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private final UserRepository users;
    private final PasswordHasher passwordHasher;
    private final AccessTokenService accessTokens;
    private final LongSupplier idGenerator;
    private final RefreshSessionService sessions;
    private final TransactionalAuditService auditService;
    private final TraceContextView traceContext;

    public UserAccountService(UserRepository users, PasswordHasher passwordHasher,
                              AccessTokenService accessTokens, LongSupplier idGenerator,
                              RefreshSessionService sessions, TransactionalAuditService auditService,
                              TraceContextView traceContext) {
        this.users = users;
        this.passwordHasher = passwordHasher;
        this.accessTokens = accessTokens;
        this.idGenerator = idGenerator;
        this.sessions = sessions;
        this.auditService = auditService;
        this.traceContext = traceContext;
    }

    /** Compatibility constructor for focused unit tests that do not exercise audited operations. */
    public UserAccountService(UserRepository users, PasswordHasher passwordHasher,
                              AccessTokenService accessTokens, LongSupplier idGenerator,
                              RefreshSessionService sessions) {
        this(users, passwordHasher, accessTokens, idGenerator, sessions,
                new TransactionalAuditService(event -> { }), () -> java.util.Optional.of(TraceId.generate()));
    }

    @Transactional
    public UserAccount register(String email, String rawPassword, String nickname) {
        String normalizedEmail = normalizeEmail(email);
        validatePassword(rawPassword);
        String normalizedNickname = normalizeNickname(nickname, normalizedEmail);
        if (users.findByEmail(normalizedEmail).isPresent()) {
            throw new UserException(UserErrorCode.EMAIL_ALREADY_REGISTERED, "duplicate email");
        }
        UserAccount account = new UserAccount(idGenerator.getAsLong(), normalizedEmail,
                passwordHasher.hash(rawPassword), normalizedNickname, null, null, AccountStatus.ACTIVE,
                1L, false, null, Set.of("USER"));
        try {
            users.insert(account);
        } catch (DataIntegrityViolationException ex) {
            throw new UserException(UserErrorCode.EMAIL_ALREADY_REGISTERED, "duplicate email");
        }
        return users.findById(account.id()).orElseThrow(() ->
                new IllegalStateException("created account was not found"));
    }

    public AuthenticationResult authenticate(String email, String rawPassword) {
        UserAccount account = users.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new UserException(UserErrorCode.INVALID_CREDENTIALS, "unknown email"));
        if (!account.enabled()) {
            throw new UserException(UserErrorCode.ACCOUNT_DISABLED, "account status=" + account.status());
        }
        if (!passwordHasher.matches(rawPassword, account.passwordHash())) {
            throw new UserException(UserErrorCode.INVALID_CREDENTIALS, "password mismatch");
        }
        if (account.mustChangePassword() && !users.temporaryPasswordActive(account.id(), account.tokenVersion())) {
            throw new UserException(UserErrorCode.TEMPORARY_PASSWORD_EXPIRED, "temporary password expired");
        }
        return issueAccess(account);
    }

    public AuthenticationResult issueAccess(UserAccount account) {
        var issued = accessTokens.issue(account.id(), account.roles(), account.tokenVersion());
        return new AuthenticationResult(account, issued.token(), issued.expiresIn());
    }

    public UserAccount get(long userId) {
        return users.findById(userId).orElseThrow(() -> new UserException(UserErrorCode.ACCOUNT_NOT_FOUND, "user id"));
    }

    @Transactional
    public UserAccount updateProfile(long userId, String nickname, Long avatarFileId, String bio) {
        UserAccount current = get(userId);
        String normalizedNickname = normalizeNickname(nickname, current.email());
        if (bio != null && bio.length() > 500) throw new IllegalArgumentException("bio length is invalid");
        users.updateProfile(userId, normalizedNickname, avatarFileId, bio == null ? null : bio.trim());
        return get(userId);
    }

    @Transactional
    public void changePassword(long userId, String currentPassword, String newPassword) {
        UserAccount account = get(userId);
        if (!passwordHasher.matches(currentPassword, account.passwordHash())) {
            throw new UserException(UserErrorCode.CURRENT_PASSWORD_INVALID, "current password mismatch");
        }
        validatePassword(newPassword);
        users.updatePassword(userId, passwordHasher.hash(newPassword));
        sessions.revokeAll(userId);
    }

    /** Generates a password that is returned only to the caller and never audited or persisted in plaintext. */
    @Transactional
    public TemporaryPasswordResult resetToTemporaryPassword(long targetUserId, long actorId, Set<String> actorRoles,
                                                            String reason) {
        UserAccount target = get(targetUserId);
        String normalizedReason = normalizeReason(reason);
        String temporaryPassword = generateTemporaryPassword();
        Instant expiresAt = Instant.now().plus(TEMPORARY_PASSWORD_TTL);
        users.resetPassword(target.id(), passwordHasher.hash(temporaryPassword), idGenerator.getAsLong(), actorId,
                normalizedReason, expiresAt);
        sessions.revokeAll(target.id());
        writeAudit(actorId, actorRoles, "TEMPORARY_PASSWORD_RESET", target.id(), AuditResult.SUCCESS, null);
        return new TemporaryPasswordResult(temporaryPassword, expiresAt);
    }

    /** One-shot startup path. The role row lock makes concurrent application starts idempotent. */
    @Transactional
    public SuperAdminBootstrapProbe.Outcome bootstrapSuperAdmin(BootstrapSuperAdmin input) {
        var existing = users.findSuperAdminIdForUpdate();
        if (existing.isPresent()) {
            return SuperAdminBootstrapProbe.alreadyExists(existing.getAsLong());
        }
        String normalizedEmail = normalizeEmail(input.email());
        if (users.findByEmail(normalizedEmail).isPresent()) {
            throw new IllegalStateException("bootstrap email already belongs to a non-super-admin account");
        }
        validatePassword(input.rawPassword());
        UserAccount account = new UserAccount(idGenerator.getAsLong(), normalizedEmail,
                passwordHasher.hash(input.rawPassword()), "Super Admin", null, null, AccountStatus.ACTIVE,
                1L, true, null, Set.of(HeartIslandRoles.USER, HeartIslandRoles.SUPER_ADMIN));
        users.insert(account);
        users.grantRole(account.id(), HeartIslandRoles.SUPER_ADMIN, null);
        users.recordTemporaryPasswordReset(account.id(), account.tokenVersion(), null, "SYSTEM_BOOTSTRAP",
                Instant.now().plus(TEMPORARY_PASSWORD_TTL), idGenerator.getAsLong());
        writeAudit(null, Set.of("SYSTEM_BOOTSTRAP"), "SUPER_ADMIN_BOOTSTRAP", account.id(), AuditResult.SUCCESS, null);
        return SuperAdminBootstrapProbe.created(account.id());
    }

    private void writeAudit(Long actorId, Set<String> actorRoles, String action, long targetUserId,
                            AuditResult result, String errorCode) {
        String traceId = traceContext.currentTraceId().orElseGet(TraceId::generate).value();
        String roleSnapshot = actorRoles.stream().sorted().map(role -> "\"" + role + "\"")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        auditService.writeWithBusinessTransaction(new AuditEvent(traceId, TraceId.generate().value().substring(0, 16), actorId,
                roleSnapshot, action, "USER", Long.toString(targetUserId), result, errorCode, 0L, Instant.now()));
    }

    static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email must not be blank");
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 254 || !normalized.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new IllegalArgumentException("email format is invalid");
        }
        return normalized;
    }

    private static String normalizeNickname(String nickname, String normalizedEmail) {
        String value = nickname == null || nickname.isBlank() ? normalizedEmail.substring(0, normalizedEmail.indexOf('@')) : nickname.trim();
        if (value.isBlank() || value.length() > 50) {
            throw new IllegalArgumentException("nickname length is invalid");
        }
        return value;
    }

    private static void validatePassword(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < 8 || rawPassword.length() > 72) {
            throw new IllegalArgumentException("password length is invalid");
        }
    }

    private static String normalizeReason(String reason) {
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new IllegalArgumentException("reason length is invalid");
        }
        return reason.trim();
    }

    private static String generateTemporaryPassword() {
        char[] password = new char[20];
        for (int i = 0; i < password.length; i++) {
            password[i] = TEMPORARY_PASSWORD_ALPHABET[SECURE_RANDOM.nextInt(TEMPORARY_PASSWORD_ALPHABET.length)];
        }
        return new String(password);
    }
}
