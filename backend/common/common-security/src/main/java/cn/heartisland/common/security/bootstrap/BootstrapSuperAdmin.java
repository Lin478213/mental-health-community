package cn.heartisland.common.security.bootstrap;

import jakarta.validation.constraints.NotBlank;

/**
 * Configuration for the one-shot super-admin bootstrap described in plan §5.13.
 *
 * <p>The first version does NOT expose a public HTTP endpoint for creating the first
 * super-admin; Instead, heart-island-app feeds the bootstrap Secret into
 * {@code BootstrapSuperAdminInitializer} which runs once at startup, only when no
 * super-admin exists yet, and never again — even if the Secret remains mounted.
 *
 * <p>Bootstrap input is supplied through this record so unit tests can construct it
 * without touching environment variables; the heart-island-app module reads
 * {@code heart-island.bootstrap.super-admin.email/.password} (only at startup, via Secret
 * or env) and produces the record via its own validated {@link org.springframework.boot.context.properties.ConfigurationProperties}
 * — that wiring is in heart-island-app so it can stay a non-bean during normal operation.
 */
public record BootstrapSuperAdmin(@NotBlank String email, @NotBlank String rawPassword) {

    public BootstrapSuperAdmin {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email must not be blank");
        }
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("rawPassword must not be blank");
        }
    }
}