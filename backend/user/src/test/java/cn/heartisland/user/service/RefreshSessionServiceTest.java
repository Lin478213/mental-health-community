package cn.heartisland.user.service;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.token.IssuedRefreshToken;
import cn.heartisland.common.security.token.RefreshTokenService;
import cn.heartisland.user.UserException;
import cn.heartisland.user.entity.AccountStatus;
import cn.heartisland.user.entity.RefreshSession;
import cn.heartisland.user.entity.RotatedRefreshToken;
import cn.heartisland.user.entity.UserAccount;
import cn.heartisland.user.repository.RefreshSessionRepository;
import cn.heartisland.user.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RefreshSessionServiceTest {

    @Test
    void rotatesActiveSessionAndLinksReplacement() {
        RefreshSessionRepository sessions = mock(RefreshSessionRepository.class);
        UserRepository users = mock(UserRepository.class);
        RefreshTokenService tokens = mock(RefreshTokenService.class);
        Instant future = Instant.now().plusSeconds(3600);
        RefreshSession current = new RefreshSession(10L, 42L, "old-hash", "family", "device", future, null, null);
        RefreshSession replacement = new RefreshSession(11L, 42L, "new-hash", "family", "device", future, null, null);
        IssuedRefreshToken issued = new IssuedRefreshToken("new-token", "family", "device", future);
        when(tokens.hash("old-token")).thenReturn("old-hash");
        when(tokens.hash("new-token")).thenReturn("new-hash");
        when(sessions.findByTokenHashForUpdate("old-hash")).thenReturn(Optional.of(current));
        when(sessions.findByTokenHashForUpdate("new-hash")).thenReturn(Optional.of(replacement));
        when(users.findById(42L)).thenReturn(Optional.of(activeUser()));
        when(tokens.issue("family", "device")).thenReturn(issued);

        RotatedRefreshToken result = new RefreshSessionService(sessions, users, tokens, () -> 11L)
                .rotate("old-token");

        assertThat(result.token().token()).isEqualTo("new-token");
        verify(sessions).insert(new RefreshSession(11L, 42L, "new-hash", "family", "device", future, null, null));
        verify(sessions).revokeAndReplace(org.mockito.ArgumentMatchers.eq(10L),
                org.mockito.ArgumentMatchers.eq(11L), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void reusedSessionRevokesWholeFamily() {
        RefreshSessionRepository sessions = mock(RefreshSessionRepository.class);
        RefreshTokenService tokens = mock(RefreshTokenService.class);
        when(tokens.hash("old-token")).thenReturn("old-hash");
        when(sessions.findByTokenHashForUpdate("old-hash")).thenReturn(Optional.of(new RefreshSession(
                10L, 42L, "old-hash", "family", "device", Instant.now().plusSeconds(3600), Instant.now(), 11L)));

        assertThatThrownBy(() -> new RefreshSessionService(sessions, mock(UserRepository.class), tokens, () -> 12L)
                .rotate("old-token"))
                .isInstanceOf(UserException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.REFRESH_TOKEN_REUSE);
        verify(sessions).revokeFamily(org.mockito.ArgumentMatchers.eq("family"), org.mockito.ArgumentMatchers.any());
    }

    private static UserAccount activeUser() {
        return new UserAccount(42L, "user@example.com", "hash", "User", null, null, AccountStatus.ACTIVE,
                1L, false, null, Set.of("USER"));
    }
}
