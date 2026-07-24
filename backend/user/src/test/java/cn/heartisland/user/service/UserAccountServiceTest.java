package cn.heartisland.user.service;

import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.common.security.token.IssuedAccessToken;
import cn.heartisland.user.UserErrorCode;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.AccountStatus;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.service.RefreshSessionService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserAccountServiceTest {

    @Test
    void registerNormalizesEmailAndAssignsDefaultRole() {
        UserRepository users = mock(UserRepository.class);
        PasswordHasher passwords = mock(PasswordHasher.class);
        AccessTokenService accessTokens = mock(AccessTokenService.class);
        UserAccount created = account(42L, AccountStatus.ACTIVE);
        when(users.findByEmail("user@example.com")).thenReturn(Optional.empty());
        when(passwords.hash("correct-password")).thenReturn("bcrypt-hash");
        when(users.findById(42L)).thenReturn(Optional.of(created));

        UserAccount result = new UserAccountService(users, passwords, accessTokens, () -> 42L, mock(RefreshSessionService.class))
                .register(" User@Example.com ", "correct-password", "  Alice  ");

        assertThat(result).isEqualTo(created);
        verify(users).insert(any(UserAccount.class));
    }

    @Test
    void registerRejectsDuplicateEmail() {
        UserRepository users = mock(UserRepository.class);
        when(users.findByEmail("user@example.com")).thenReturn(Optional.of(account(42L, AccountStatus.ACTIVE)));

        assertThatThrownBy(() -> new UserAccountService(users, mock(PasswordHasher.class),
                mock(AccessTokenService.class), () -> 43L, mock(RefreshSessionService.class)).register("user@example.com", "correct-password", "Alice"))
                .isInstanceOf(UserException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.EMAIL_ALREADY_REGISTERED);
    }

    @Test
    void authenticateRejectsDisabledAccountBeforeIssuingToken() {
        UserRepository users = mock(UserRepository.class);
        PasswordHasher passwords = mock(PasswordHasher.class);
        AccessTokenService accessTokens = mock(AccessTokenService.class);
        when(users.findByEmail("user@example.com")).thenReturn(Optional.of(account(42L, AccountStatus.DISABLED)));

        assertThatThrownBy(() -> new UserAccountService(users, passwords, accessTokens, () -> 43L, mock(RefreshSessionService.class))
                .authenticate("user@example.com", "correct-password"))
                .isInstanceOf(UserException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.ACCOUNT_DISABLED);
    }

    @Test
    void authenticateIssuesAccessTokenForActiveAccount() {
        UserRepository users = mock(UserRepository.class);
        PasswordHasher passwords = mock(PasswordHasher.class);
        AccessTokenService accessTokens = mock(AccessTokenService.class);
        UserAccount account = account(42L, AccountStatus.ACTIVE);
        when(users.findByEmail("user@example.com")).thenReturn(Optional.of(account));
        when(passwords.matches("correct-password", account.passwordHash())).thenReturn(true);
        when(accessTokens.issue(anyLong(), any(), anyLong())).thenReturn(new IssuedAccessToken(
                "access-token", Instant.now().plusSeconds(900), Duration.ofMinutes(15)));

        AuthenticationResult result = new UserAccountService(users, passwords, accessTokens, () -> 43L, mock(RefreshSessionService.class))
                .authenticate("user@example.com", "correct-password");

        assertThat(result.accessToken()).isEqualTo("access-token");
        verify(accessTokens).issue(42L, Set.of("USER"), 1L);
    }

    private static UserAccount account(long id, AccountStatus status) {
        return new UserAccount(id, "user@example.com", "bcrypt-hash", "Alice", null, null,
                status, 1L, false, null, Set.of("USER"));
    }
}
