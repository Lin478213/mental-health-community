package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReauthTokenServiceTest {

    private static final String SECRET = "heart-island-test-secret-key-32-bytes-xxxxx";

    private CommonSecurityProperties props;
    private ReauthTokenService service;

    @BeforeEach
    void setUp() {
        props = new CommonSecurityProperties();
        props.setJwtSecret(SECRET);
        props.setReauthTokenTtl(Duration.ofMinutes(5));
        props.setIssuer("heart-island-test");
        service = new ReauthTokenService(props);
    }

    @Test
    void issueProducesBoundTokenForUserAndOperation() {
        ReauthToken issued = service.issue(7L, "ADMIN_USER_CREATE");
        assertThat(issued.token()).isNotBlank();
        assertThat(issued.userId()).isEqualTo(7L);
        assertThat(issued.operation()).isEqualTo("ADMIN_USER_CREATE");
        assertThat(issued.expiresAt()).isAfter(java.time.Instant.now());
    }

    @Test
    void verifyAcceptsMatchingUserAndOperation() {
        ReauthToken issued = service.issue(7L, "ADMIN_USER_DISABLE");
        ReauthClaims claims = service.verify(issued.token(), 7L, "ADMIN_USER_DISABLE");
        assertThat(claims.userId()).isEqualTo(7L);
        assertThat(claims.operation()).isEqualTo("ADMIN_USER_DISABLE");
    }

    @Test
    void verifyRejectsCrossUserUse() {
        ReauthToken issued = service.issue(7L, "ADMIN_USER_CREATE");
        assertThatThrownBy(() -> service.verify(issued.token(), 999L, "ADMIN_USER_CREATE"))
                .isInstanceOf(InvalidReauthTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.REAUTH_TOKEN_INVALID);
    }

    @Test
    void verifyRejectsOperationMismatch() {
        ReauthToken issued = service.issue(7L, "ADMIN_USER_CREATE");
        assertThatThrownBy(() -> service.verify(issued.token(), 7L, "ADMIN_ROLE_GRANT"))
                .isInstanceOf(InvalidReauthTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.REAUTH_TOKEN_INVALID);
    }

    @Test
    void verifyRejectsExpiredToken() throws InterruptedException {
        props.setReauthTokenTtl(Duration.ofMillis(1));
        ReauthTokenService shortLived = new ReauthTokenService(props);
        ReauthToken issued = shortLived.issue(7L, "ADMIN_USER_CREATE");
        Thread.sleep(30);
        assertThatThrownBy(() -> shortLived.verify(issued.token(), 7L, "ADMIN_USER_CREATE"))
                .isInstanceOf(InvalidReauthTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.REAUTH_TOKEN_INVALID);
    }

    @Test
    void verifyRejectsBlankToken() {
        assertThatThrownBy(() -> service.verify("", 7L, "ADMIN_USER_CREATE"))
                .isInstanceOf(InvalidReauthTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.REAUTH_TOKEN_INVALID);
    }

    @Test
    void issueRejectsUnknownOperation() {
        assertThatThrownBy(() -> service.issue(7L, "DO_LIKE_THIS"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(7L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verifyRejectsUnknownExpectedOperation() {
        ReauthToken issued = service.issue(7L, "ADMIN_USER_CREATE");
        assertThatThrownBy(() -> service.verify(issued.token(), 7L, "DO_LIKE_THIS"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void allowedOperationsExposeAllPlanCategories() {
        assertThat(service.allowedOperations()).containsExactlyInAnyOrder(
                "ADMIN_USER_CREATE", "ADMIN_USER_DISABLE", "ADMIN_USER_ENABLE",
                "ADMIN_ROLE_GRANT", "ADMIN_ROLE_REVOKE", "IDENTITY_UNLOCK_APPROVE");
    }

    @Test
    void foreignTokenSignedByDifferentKeyRejected() {
        props.setJwtSecret("a-totally-different-secret-key-of-32-bytes-x");
        props.setIssuer("heart-island-test");
        ReauthTokenService foreign = new ReauthTokenService(props);
        ReauthToken foreignToken = foreign.issue(7L, "ADMIN_USER_CREATE");
        assertThatThrownBy(() -> service.verify(foreignToken.token(), 7L, "ADMIN_USER_CREATE"))
                .isInstanceOf(InvalidReauthTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.REAUTH_TOKEN_INVALID);
    }
}