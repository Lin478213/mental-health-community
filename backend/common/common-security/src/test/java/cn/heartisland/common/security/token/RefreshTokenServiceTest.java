package cn.heartisland.common.security.token;

import cn.heartisland.common.security.config.CommonSecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshTokenServiceTest {

    private RefreshTokenService service;

    @BeforeEach
    void setUp() {
        CommonSecurityProperties props = new CommonSecurityProperties();
        props.setRefreshTokenTtl(Duration.ofDays(7));
        service = new RefreshTokenService(props);
    }

    @Test
    void issueProducesUniqueOpaqueTokensForSameFamily() {
        IssuedRefreshToken a = service.issue("fam-1", "dev-1");
        IssuedRefreshToken b = service.issue("fam-1", "dev-1");
        assertThat(a.token()).isNotEqualTo(b.token());
        assertThat(a.familyId()).isEqualTo("fam-1");
        assertThat(a.deviceId()).isEqualTo("dev-1");
        assertThat(a.expiresAt()).isAfter(java.time.Instant.now());
    }

    @Test
    void hashIsDeterministicAndDistinctFromRaw() {
        IssuedRefreshToken issued = service.issue("fam-1", "dev-1");
        String hash1 = service.hash(issued.token());
        String hash2 = service.hash(issued.token());
        assertThat(hash1).isEqualTo(hash2);
        assertThat(hash1).hasSize(64).matches("[0-9a-f]+");
        assertThat(hash1).isNotEqualTo(issued.token());
    }

    @Test
    void matchesAcceptsValidRawAndRejectsMismatch() {
        IssuedRefreshToken issued = service.issue("fam-1", "dev-1");
        String storedHash = service.hash(issued.token());
        assertThat(service.matches(issued.token(), storedHash)).isTrue();
        assertThat(service.matches("wrong-token", storedHash)).isFalse();
    }

    @Test
    void matchesRejectsBlankInputs() {
        assertThat(service.matches("", "abc")).isFalse();
        assertThat(service.matches("abc", "")).isFalse();
        assertThat(service.matches(null, "abc")).isFalse();
    }

    @Test
    void rejectsBlankFamilyOrDevice() {
        assertThatThrownBy(() -> service.issue("", "dev-1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue("fam-1", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hashRejectsBlankInput() {
        assertThatThrownBy(() -> service.hash("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tokensAreRandomAcrossManyIssues() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            tokens.add(service.issue("fam-" + i, "dev").token());
        }
        assertThat(tokens).hasSize(50);
    }
}