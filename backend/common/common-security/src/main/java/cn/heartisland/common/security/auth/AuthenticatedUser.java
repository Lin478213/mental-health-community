package cn.heartisland.common.security.auth;

import java.util.Set;

/**
 * Authenticated principal bound into the Spring Security context by
 * {@link JwtAuthenticationFilter}. Carries the user id, role names (stable codes from
 * {@link cn.heartisland.common.security.token.HeartIslandRoles}) and the
 * {@code tokenVersion} claim — the latter is used by the filter to decide whether the
 * presented token still matches the persisted token version (revocation check).
 *
 * <p>The principal intentionally does NOT carry the email, display name or any PII: it is
 * stored in the security context (request-scoped) and exposed to downstream filters and
 * STOMP components; keeping it minimal limits what a sticky debug log or stray toString
 * could leak. Business modules that need PII read it from the user module's own APIs.
 */
public record AuthenticatedUser(long userId, Set<String> roles, long tokenVersion, boolean mustChangePassword)
        implements java.security.Principal {

    public AuthenticatedUser(long userId, Set<String> roles, long tokenVersion) {
        this(userId, roles, tokenVersion, false);
    }

    public AuthenticatedUser {
        if (userId <= 0) {
            throw new IllegalArgumentException("userId must be > 0");
        }
        if (roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("roles must not be empty");
        }
    }

    public boolean hasRole(String role) {
        return role != null && roles.contains(role);
    }

    public boolean hasAnyRole(String... roleNames) {
        if (roleNames == null) return false;
        for (String r : roleNames) {
            if (r != null && roles.contains(r)) return true;
        }
        return false;
    }

    public boolean hasAllRoles(String... roleNames) {
        if (roleNames == null || roleNames.length == 0) return true;
        for (String r : roleNames) {
            if (r == null || !roles.contains(r)) return false;
        }
        return true;
    }

    /** Stable user-destination key; deliberately contains no email or display name. */
    @Override
    public String getName() {
        return Long.toString(userId);
    }
}
