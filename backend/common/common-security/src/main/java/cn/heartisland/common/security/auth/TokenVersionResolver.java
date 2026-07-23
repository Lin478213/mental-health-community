package cn.heartisland.common.security.auth;

/**
 * Bridge to the user module's persisted token-version + account-status lookup. common-security
 * cannot depend on the user module (plan §5.2.1 dependency direction), so the user module
 * supplies this resolver as a bean; the JWT filter and the STOMP CONNECT interceptor call it
 * on every authenticated request to:
 *
 * <ul>
 *   <li>Verify the presented Access JWT's {@code tokenVersion} claim still matches the
 *       persisted value (revocation by password change, admin reset, ban, forced logout).</li>
 *   <li>Confirm the account is still enabled (a disabled or banned account must not keep
 *       an open session even before its JWT exp).</li>
 *   <li>Pass the live token version + role set back to the filter so it can build the
 *       Spring Security {@link org.springframework.security.core.Authentication}.</li>
 * </ul>
 *
 * <p>Returning {@link #unknown()} makes the filter reject the request as
 * {@link cn.heartisland.common.security.AuthErrorCode#TOKEN_REVOKED}: the only legitimate
 * reason for a missing user row is that the account was deleted between token issue and
 * presentation, which is a revocation.
 */
public interface TokenVersionResolver {

    /**
     * Look up the user's current {@link Snapshot}. Called on every authenticated HTTP/WS
     * request; callers (the filter) MUST treat this as cheap and cache or coalesce as
     * needed — common-security itself does not cache, so the user module is free to choose
     * its own strategy (Redis, in-memory, etc.).
     *
     * @param userId BIGINT business id from the JWT {@code uid} claim.
     * @return the live snapshot, or {@link #unknown()} when the user no longer exists.
     */
    Snapshot lookup(long userId);

    /** Sentinel returned when the user cannot be found; treated as revoked by the filter. */
    static Snapshot unknown() {
        return new Snapshot(-1L, java.util.Set.of(), false);
    }

    /**
     * Live per-user snapshot.
     *
     * @param tokenVersion persisted token version; mismatch with the JWT claim = revoked.
     * @param roles        live role codes; the JWT claim is treated as advisory.
     * @param enabled      account enabled flag; {@code false} rejects the request as banned.
     */
    record Snapshot(long tokenVersion, java.util.Set<String> roles, boolean enabled, boolean mustChangePassword) {
        public Snapshot(long tokenVersion, java.util.Set<String> roles, boolean enabled) {
            this(tokenVersion, roles, enabled, false);
        }

        public Snapshot {
            if (tokenVersion < 0) tokenVersion = -1L;
            roles = roles == null ? java.util.Set.of() : java.util.Set.copyOf(roles);
        }
    }
}
