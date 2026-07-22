package cn.heartisland.common.security.password;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher(10);

    @Test
    void hashProducesDistinctSaltedValuesForSameInput() {
        String a = hasher.hash("p@ssw0rd!");
        String b = hasher.hash("p@ssw0rd!");
        assertThat(a).isNotEqualTo(b);
        assertThat(a).startsWith("$2a$10$");
    }

    @Test
    void matchesAcceptsRawAndRejectsDifferent() {
        String hashed = hasher.hash("correct-horse");
        assertThat(hasher.matches("correct-horse", hashed)).isTrue();
        assertThat(hasher.matches("battery-staple", hashed)).isFalse();
    }

    @Test
    void matchesRejectsBlankInputs() {
        assertThat(hasher.matches("", "$2a$10$abc")).isFalse();
        assertThat(hasher.matches("x", "")).isFalse();
        assertThat(hasher.matches(null, "$2a$10$abc")).isFalse();
    }

    @Test
    void rejectsCostOutOfBounds() {
        assertThatThrownBy(() -> new PasswordHasher(3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PasswordHasher(32)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void needsUpgradeTrueForBlankAndFalseForSameEncoderHash() {
        PasswordHasher strong = new PasswordHasher(10);
        // Empty/blank hash always reports needsUpgrade because upgradeEncoding
        // rejects malformed strings as incompatible with the current encoder.
        assertThat(strong.needsUpgrade("")).isTrue();
        // A hash produced by the same encoder has matching BCrypt version prefix
        // and strength, so the encoder treats it as not-needing-upgrade.
        assertThat(strong.needsUpgrade(strong.hash("x"))).isFalse();
    }

    @Test
    void hashRejectsBlankInput() {
        assertThatThrownBy(() -> hasher.hash("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> hasher.hash(null)).isInstanceOf(IllegalArgumentException.class);
    }
}