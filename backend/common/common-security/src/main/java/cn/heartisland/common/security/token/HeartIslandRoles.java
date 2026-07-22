package cn.heartisland.common.security.token;

import java.util.Set;

/**
 * Heart-island role names. Stable string codes are used in JWT claims, audit snapshots,
 * and the database; Java ordinals are forbidden per plan §6.1.
 */
public final class HeartIslandRoles {

    public static final String USER = "USER";
    public static final String VOLUNTEER = "VOLUNTEER";
    public static final String COUNSELOR = "COUNSELOR";
    public static final String ADMIN = "ADMIN";
    public static final String SUPER_ADMIN = "SUPER_ADMIN";

    public static final Set<String> ALL = Set.of(USER, VOLUNTEER, COUNSELOR, ADMIN, SUPER_ADMIN);

    private HeartIslandRoles() {}
}