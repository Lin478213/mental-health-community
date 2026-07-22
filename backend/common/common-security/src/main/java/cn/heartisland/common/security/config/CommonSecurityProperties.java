package cn.heartisland.common.security.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Configuration for {@code common-security}. Defaults mirror plan §6.4:
 * <ul>
 *   <li>Access JWT: 15 minutes; transmitted via {@code Authorization: Bearer} on REST and
 *       STOMP {@code CONNECT}, kept only in JS memory by the front end.</li>
 *   <li>Refresh token: 7 days, opaque, rotated on every refresh; only its SHA-256 hash,
 *       family id, device session and expiry are persisted by the user module.</li>
 *   <li>Reauthentication: 5-minute short-lived credential bound to user + operation
 *       category; not a general Access Token.</li>
 * </ul>
 *
 * <p>Values are defaults only; business modules override through {@code application.yml}
 * or environment variables. The signing key MUST be supplied via Secret (I-01B) or env;
 * a placeholder default is kept here only so the test profile can boot — it is explicitly
 * rejected when {@code heart-island.environment=production}.
 */
@Validated
@ConfigurationProperties(prefix = "heart-island.security")
public class CommonSecurityProperties {

    /** HMAC-SHA256 signing key for Access JWT. Base64 or plain; must be overridden in prod. */
    @NotBlank
    private String jwtSecret = "heart-island-dev-jwt-secret-do-not-use-in-production-32B";

    @NotNull
    private Duration accessTokenTtl = Duration.ofMinutes(15);

    @NotNull
    private Duration refreshTokenTtl = Duration.ofDays(7);

    @NotNull
    private Duration reauthTokenTtl = Duration.ofMinutes(5);

    /** BCrypt cost; plan §6.4 keeps it configuration-driven so prod can raise it via ADR. */
    @Min(4)
    private int bcryptCost = 10;

    /** Issuer claim for Access JWT. */
    @NotBlank
    private String issuer = "heart-island";

    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }
    public Duration getAccessTokenTtl() { return accessTokenTtl; }
    public void setAccessTokenTtl(Duration accessTokenTtl) { this.accessTokenTtl = accessTokenTtl; }
    public Duration getRefreshTokenTtl() { return refreshTokenTtl; }
    public void setRefreshTokenTtl(Duration refreshTokenTtl) { this.refreshTokenTtl = refreshTokenTtl; }
    public Duration getReauthTokenTtl() { return reauthTokenTtl; }
    public void setReauthTokenTtl(Duration reauthTokenTtl) { this.reauthTokenTtl = reauthTokenTtl; }
    public int getBcryptCost() { return bcryptCost; }
    public void setBcryptCost(int bcryptCost) { this.bcryptCost = bcryptCost; }
    public String getIssuer() { return issuer; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
}