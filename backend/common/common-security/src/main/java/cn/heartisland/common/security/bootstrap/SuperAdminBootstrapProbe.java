package cn.heartisland.common.security.bootstrap;

/**
 * Strategy interface implemented by the user module (plan §5.13.1) — common-security
 * cannot depend on {@code user}, so the actual "is there already a super-admin?" probe
 * and the "create the first super-admin" write live there. The ApplicationRunner installed
 * by common-security calls this probe once at startup:
 *
 * <ol>
 *   <li>If a super-admin already exists → no-op, and the rejection is logged so repeated
 *       mounts of the bootstrap Secret cannot overwrite or replace an existing account.</li>
 *   <li>If no super-admin exists AND a {@link BootstrapSuperAdmin} is supplied → create the
 *       account with BCrypt-hashed password, {@code must_change_password=true}, and a
 *       {@code SYSTEM_BOOTSTRAP} audit record; never log the password.</li>
 *   <li>If no super-admin exists AND no input is supplied → the bootstrap is skipped with a
 *       loud WARN so operators know the system started without a super-admin.</li>
 * </ol>
 *
 * <p>The probe returns a small outcome record so unit tests can assert each branch; the
 * ApplicationRunner in common-security simply logs the result.
 */
public interface SuperAdminBootstrapProbe {

    /**
     * @param input the bootstrap Secret / env-derived credentials; may be {@code null},
     *              in which case the probe skips creation with a warning.
     */
    Outcome bootstrap(BootstrapSuperAdmin input);

    /** Sentinel returned when the operator did not supply bootstrap input. */
    static Outcome skipped(String reason) {
        return new Outcome(Status.SKIPPED, reason, -1L);
    }

    /** Sentinel returned when a super-admin already existed. */
    static Outcome alreadyExists(long existingUserId) {
        return new Outcome(Status.ALREADY_PRESENT, "already-present", existingUserId);
    }

    /** Returned when the probe created the first super-admin. */
    static Outcome created(long newUserId) {
        return new Outcome(Status.CREATED, "created", newUserId);
    }

    enum Status { SKIPPED, CREATED, ALREADY_PRESENT }

    /**
     * @param status      outcome of the probe; see {@link Status} members.
     * @param reason     short human-readable reason (no secrets!)
     * @param userId     pre-existing or newly-created user id when applicable, else {@code -1}.
     */
    record Outcome(Status status, String reason, long userId) {
        public Outcome {
            if (status == null) {
                throw new IllegalArgumentException("status must not be null");
            }
        }
    }
}