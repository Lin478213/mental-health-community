package cn.heartisland.user.service;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.token.IssuedRefreshToken;
import cn.heartisland.common.security.token.RefreshTokenService;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.RefreshSession;
import cn.heartisland.user.entity.RotatedRefreshToken;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.repository.RefreshSessionRepository;
import cn.heartisland.user.repository.UserRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;
import java.util.function.LongSupplier;

public class RefreshSessionService {
    private final RefreshSessionRepository sessions;
    private final UserRepository users;
    private final RefreshTokenService tokens;
    private final LongSupplier idGenerator;

    public RefreshSessionService(RefreshSessionRepository sessions, UserRepository users,
                                 RefreshTokenService tokens, LongSupplier idGenerator) {
        this.sessions = sessions;
        this.users = users;
        this.tokens = tokens;
        this.idGenerator = idGenerator;
    }

    @Transactional
    public IssuedRefreshToken create(UserAccount user) {
        return create(user.id(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
    }

    @Transactional(noRollbackFor = UserException.class)
    public RotatedRefreshToken rotate(String rawToken) {
        RefreshSession current = sessions.findByTokenHashForUpdate(tokens.hash(rawToken))
                .orElseThrow(() -> new UserException(AuthErrorCode.TOKEN_INVALID, "unknown refresh token"));
        Instant now = Instant.now();
        if (!current.activeAt(now)) {
            sessions.revokeFamily(current.familyId(), now);
            throw new UserException(AuthErrorCode.REFRESH_TOKEN_REUSE, "refresh token reuse");
        }
        UserAccount user = users.findById(current.userId())
                .orElseThrow(() -> new UserException(AuthErrorCode.TOKEN_REVOKED, "account missing"));
        if (!user.enabled()) {
            sessions.revokeFamily(current.familyId(), now);
            throw new UserException(AuthErrorCode.TOKEN_REVOKED, "account disabled");
        }
        IssuedRefreshToken replacement = create(user.id(), current.familyId(), current.deviceId());
        RefreshSession replacementRow = sessions.findByTokenHashForUpdate(tokens.hash(replacement.token()))
                .orElseThrow(() -> new IllegalStateException("replacement session not found"));
        sessions.revokeAndReplace(current.id(), replacementRow.id(), now);
        return new RotatedRefreshToken(user, replacement);
    }

    @Transactional
    public void revokeAll(long userId) {
        sessions.revokeUser(userId, Instant.now());
    }

    private IssuedRefreshToken create(long userId, String familyId, String deviceId) {
        IssuedRefreshToken issued = tokens.issue(familyId, deviceId);
        sessions.insert(new RefreshSession(idGenerator.getAsLong(), userId, tokens.hash(issued.token()),
                issued.familyId(), issued.deviceId(), issued.expiresAt(), null, null));
        return issued;
    }
}
