package cn.heartisland.common.security.auth;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AuthenticatedUserTest {
    @Test
    void principalNameIsStableUserDestinationKeyWithoutPii() {
        AuthenticatedUser user = new AuthenticatedUser(42L, Set.of("USER"), 7L);
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(user, null);

        assertThat(user.getName()).isEqualTo("42");
        assertThat(authentication.getName()).isEqualTo("42");
    }
}
