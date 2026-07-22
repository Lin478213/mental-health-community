package cn.heartisland.common.security.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationRunner;

/**
 * Hooks super-admin bootstrap execution into the Spring Boot startup sequence. The runner
 * is installed by {@code CommonSecurityAutoConfiguration} so heart-island-app gets the
 * bootstrap behaviour as soon as the heart-island-app module declares a
 * {@link SuperAdminBootstrapProbe} bean (plan §5.13 mandates the probe belongs to user).
 *
 * <p>Ordering is intentionally left to Spring Boot's defaults; plan §5.13 requires the
 * bootstrap to be recorded as {@code SYSTEM_BOOTSTRAP} audit event and to be idempotent
 * across restarts, both of which the user module's probe implementation guarantees. If no
 * probe bean is registered (e.g. while {@code user} is not yet implemented), the runner is
 * skipped via the {@code ObjectProvider} guard so common-security stays self-contained.
 *
 * <p>{@link BootstrapSuperAdmin} input is supplied through the constructor so unit tests
 * can exercise the runner without standing up the full application context.
 */
public class SuperAdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminBootstrapRunner.class);

    private final ObjectProvider<SuperAdminBootstrapProbe> probeProvider;
    private final BootstrapSuperAdmin input;

    public SuperAdminBootstrapRunner(ObjectProvider<SuperAdminBootstrapProbe> probeProvider,
                                     BootstrapSuperAdmin input) {
        this.probeProvider = probeProvider;
        this.input = input;
    }

    @Override
    public void run(org.springframework.boot.ApplicationArguments args) {
        SuperAdminBootstrapProbe probe = probeProvider.getIfAvailable();
        if (probe == null) {
            log.debug("SuperAdminBootstrapProbe not registered; skipping bootstrap (user module not yet wired)");
            return;
        }
        SuperAdminBootstrapProbe.Outcome outcome = probe.bootstrap(input);
        switch (outcome.status()) {
            case CREATED -> log.info("Super-admin bootstrap created user id={}", outcome.userId());
            case ALREADY_PRESENT -> log.info("Super-admin already exists (user id={}); bootstrap is a no-op", outcome.userId());
            case SKIPPED -> log.warn("Super-admin bootstrap skipped: {}", outcome.reason());
        }
    }

    /** Visible for tests so they can assert the wired input without reflection. */
    public BootstrapSuperAdmin input() {
        return input;
    }
}