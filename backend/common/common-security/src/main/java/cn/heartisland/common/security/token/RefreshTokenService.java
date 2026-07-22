package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.config.CommonSecurityProperties;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Generates opaque refresh tokens and their SHA-256 hashes. The user module persists only
 * the hash, family id, device session id and expiry (plan §6.4). Verification is left to
 * the user module because the comparison has to be constant-time against the persisted
 * row and has to track reuse-detection state (a rotated member reused → revoke the family).
 *
 * <p>The raw token is returned to the caller and never leaves that one transaction; the
 * caller is responsible for discarding it after writing the {@code Set-Cookie}.
 */
public class RefreshTokenService {

    private final SecureRandom random;
    private final CommonSecurityProperties props;

    public RefreshTokenService(CommonSecurityProperties props) {
        this(props, new SecureRandom());
    }

    /** Visible for tests so deterministic sources can be injected. */
    RefreshTokenService(CommonSecurityProperties props, SecureRandom random) {
        this.props = props;
        this.random = random;
    }

    /**
     * Mint a new refresh token for the given family and device. Rotation produces a fresh
     * random value; the caller persists the hash, family id, device id and {@link #expiresAt}.
     */
    public IssuedRefreshToken issue(String familyId, String deviceId) {
        if (familyId == null || familyId.isBlank()) {
            throw new IllegalArgumentException("familyId must not be blank");
        }
        if (deviceId == null || deviceId.isBlank()) {
            throw new IllegalArgumentException("deviceId must not be blank");
        }
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant expiresAt = Instant.now().plus(props.getRefreshTokenTtl());
        return new IssuedRefreshToken(token, familyId, deviceId, expiresAt);
    }

    /** SHA-256 hash of the raw token; persisted by the user module. */
    public String hash(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new IllegalArgumentException("rawToken must not be blank");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandated by the JCA; unreachable in practice.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Constant-time hash comparison; returns false on either blank input. */
    public boolean matches(String rawToken, String storedHash) {
        if (rawToken == null || rawToken.isBlank() || storedHash == null || storedHash.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(hash(rawToken).getBytes(StandardCharsets.UTF_8),
                storedHash.getBytes(StandardCharsets.UTF_8));
    }

    /** {@link AuthErrorCode#TOKEN_INVALID} wraps an opaque-token failure uniformly. */
    public InvalidAccessTokenException invalidWrap(String detail) {
        return new InvalidAccessTokenException(AuthErrorCode.TOKEN_INVALID, detail);
    }
}