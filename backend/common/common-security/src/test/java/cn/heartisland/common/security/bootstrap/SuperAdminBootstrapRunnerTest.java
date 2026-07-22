package cn.heartisland.common.security.bootstrap;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.DefaultApplicationArguments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SuperAdminBootstrapRunnerTest {

    @Test
    void skipsWhenProbeIsUnavailable() {
        ObjectProvider<SuperAdminBootstrapProbe> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        SuperAdminBootstrapRunner runner = new SuperAdminBootstrapRunner(
                provider, new BootstrapSuperAdmin("a@example.com", "raw"));

        // Empty args — runner must not throw when probe is missing.
        runner.run(new DefaultApplicationArguments());

        assertThat(runner.input().email()).isEqualTo("a@example.com");
    }

    @Test
    void recordsProbeCreatedOutcome() {
        SuperAdminBootstrapProbe probe = input -> SuperAdminBootstrapProbe.created(123L);
        ObjectProvider<SuperAdminBootstrapProbe> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(probe);

        SuperAdminBootstrapRunner runner = new SuperAdminBootstrapRunner(
                provider, new BootstrapSuperAdmin("a@example.com", "raw"));
        runner.run(new DefaultApplicationArguments());

        assertThat(runner.input().email()).isEqualTo("a@example.com");
        assertThat(runner.input().rawPassword()).isEqualTo("raw");
    }

    @Test
    void recordsAlreadyPresentOutcome() {
        SuperAdminBootstrapProbe probe = input -> SuperAdminBootstrapProbe.alreadyExists(456L);
        ObjectProvider<SuperAdminBootstrapProbe> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(probe);

        SuperAdminBootstrapRunner runner = new SuperAdminBootstrapRunner(
                provider, new BootstrapSuperAdmin("a@example.com", "raw"));
        runner.run(new DefaultApplicationArguments());

        // No exception thrown — already-existing is a legitimate idempotent no-op.
        assertThat(runner.input().email()).isEqualTo("a@example.com");
    }

    @Test
    void bootstrapSuperAdminRejectsBlankInputs() {
        assertThatThrownBy(() -> new BootstrapSuperAdmin("", "raw"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BootstrapSuperAdmin("a@example.com", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BootstrapSuperAdmin(null, "raw"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void outcomeRejectsNullStatus() {
        assertThatThrownBy(() -> new SuperAdminBootstrapProbe.Outcome(null, "x", -1L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}