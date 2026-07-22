package cn.heartisland.common.security.password;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Thin façade over {@link BCryptPasswordEncoder} so business modules don't reach into
 * Spring Security's API directly. The cost factor is sourced from
 * {@link cn.heartisland.common.security.config.CommonSecurityProperties} by the
 * auto-configuration so production can raise it via ADR without code edits.
 *
 * <p>Plan §6.4: BCrypt is the only password hashing algorithm in v1; raw or already-hashed
 * passwords are never logged, audited, or shipped in events.
 */
public class PasswordHasher {

    private final BCryptPasswordEncoder encoder;

    public PasswordHasher(int cost) {
        if (cost < 4 || cost > 31) {
            throw new IllegalArgumentException("bcrypt cost must be in [4, 31]");
        }
        this.encoder = new BCryptPasswordEncoder(cost);
    }

    /** Hash a raw password; the salt is embedded in the returned string. */
    public String hash(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("rawPassword must not be blank");
        }
        return encoder.encode(rawPassword);
    }

    /** Verify a raw candidate against a previously hashed value. Constant-time on the encoder. */
    public boolean matches(String rawPassword, String hashed) {
        if (rawPassword == null || rawPassword.isBlank() || hashed == null || hashed.isBlank()) {
            return false;
        }
        return encoder.matches(rawPassword, hashed);
    }

    /** True when {@code hashed} is blank or was produced by a weaker encoder (needs rehash). */
    public boolean needsUpgrade(String hashed) {
        if (hashed == null || hashed.isBlank()) {
            return true;
        }
        // Spring's BCryptPasswordEncoder.upgradeEncoding returns TRUE when the stored
        // encoding is weaker than the current encoder (different BCrypt version prefix or
        // lower cost) and therefore should be re-hashed. Returning the encoder's verdict
        // directly keeps the contract aligned with Spring's own semantics.
        return encoder.upgradeEncoding(hashed);
    }
}