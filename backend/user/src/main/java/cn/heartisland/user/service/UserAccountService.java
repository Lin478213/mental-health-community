package cn.heartisland.user.service;

import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.user.UserErrorCode;
import cn.heartisland.user.UserException;
import cn.heartisland.user.model.AccountStatus;
import cn.heartisland.user.model.UserAccount;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.session.RefreshSessionService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Set;
import java.util.function.LongSupplier;

public class UserAccountService {
    private final UserRepository users;
    private final PasswordHasher passwordHasher;
    private final AccessTokenService accessTokens;
    private final LongSupplier idGenerator;
    private final RefreshSessionService sessions;

    public UserAccountService(UserRepository users, PasswordHasher passwordHasher,
                              AccessTokenService accessTokens, LongSupplier idGenerator,
                              RefreshSessionService sessions) {
        this.users = users;
        this.passwordHasher = passwordHasher;
        this.accessTokens = accessTokens;
        this.idGenerator = idGenerator;
        this.sessions = sessions;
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
}
