package cn.heartisland.common.security.token;

import cn.heartisland.common.security.AuthErrorCode;
import cn.heartisland.common.security.config.CommonSecurityProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessTokenServiceTest {

    private static final String SECRET = "heart-island-test-secret-key-32-bytes-xxxxx";
    private CommonSecurityProperties props;
    private AccessTokenService service;

    @BeforeEach
    void setUp() {
        props = new CommonSecurityProperties();
        props.setJwtSecret(SECRET);
        props.setAccessTokenTtl(Duration.ofMinutes(15));
        props.setIssuer("heart-island-test");
        service = new AccessTokenService(props);
    }

    @Test
    void issueProducesVerifiableTokenWithExpectedClaims() {
        IssuedAccessToken issued = service.issue(42L, Set.of("USER", "ADMIN"), 7L);
        assertThat(issued.token()).isNotBlank();
        assertThat(issued.expiresIn()).isEqualTo(Duration.ofMinutes(15));
        assertThat(issued.expiresAt()).isAfter(java.time.Instant.now());

        AccessClaims claims = service.verify(issued.token(), 7L);
        assertThat(claims.userId()).isEqualTo(42L);
        assertThat(claims.roles()).containsExactlyInAnyOrder("USER", "ADMIN");
        assertThat(claims.tokenVersion()).isEqualTo(7L);
    }

    @Test
    void verifyWithoutVersionReturnsTokenVersionForResolverComparison() {
        IssuedAccessToken issued = service.issue(99L, Set.of("USER"), 3L);
        AccessClaims claims = service.verifyWithoutVersion(issued.token());
        assertThat(claims.tokenVersion()).isEqualTo(3L);
        assertThat(claims.userId()).isEqualTo(99L);
    }

    @Test
    void verifyRejectsVersionMismatchWithTokenRevoked() {
        IssuedAccessToken issued = service.issue(42L, Set.of("USER"), 1L);
        assertThatThrownBy(() -> service.verify(issued.token(), 2L))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_REVOKED);
    }

    @Test
    void verifyRejectsExpiredTokenAsInvalid() throws InterruptedException {
        props.setAccessTokenTtl(Duration.ofMillis(1));
        AccessTokenService shortLived = new AccessTokenService(props);
        IssuedAccessToken issued = shortLived.issue(42L, Set.of("USER"), 1L);
        Thread.sleep(50);
        assertThatThrownBy(() -> shortLived.verify(issued.token(), 1L))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_INVALID);
    }

    @Test
    void verifyRejectsTamperedSignature() {
        IssuedAccessToken issued = service.issue(42L, Set.of("USER"), 1L);
        String tampered = issued.token().substring(0, issued.token().length() - 5) + "ABCDE";
        assertThatThrownBy(() -> service.verify(tampered, 1L))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_INVALID);
    }

    @Test
    void verifyRejectsWrongIssuer() {
        SecretKey foreignKey = Keys.hmacShaKeyFor(("foreign-key-of-sufficient-length-" + "X".repeat(20)).getBytes(StandardCharsets.UTF_8));
        String foreign = Jwts.builder()
                .issuer("not-heart-island")
                .subject("42")
                .claim(AccessTokenService.CLAIM_USER_ID, 42L)
                .claim(AccessTokenService.CLAIM_ROLES, Set.of("USER"))
                .claim(AccessTokenService.CLAIM_TOKEN_VERSION, 1L)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(foreignKey)
                .compact();
        assertThatThrownBy(() -> service.verify(foreign, 1L))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_INVALID);
    }

    @Test
    void verifyRejectsBlankToken() {
        assertThatThrownBy(() -> service.verify("", 1L))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_INVALID);
    }

    @Test
    void issueRejectsEmptyRoles() {
        assertThatThrownBy(() -> service.issue(42L, Set.of(), 1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.issue(42L, null, 1L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verifyRejectsForeignSigningKey() {
        IssuedAccessToken issued = service.issue(42L, Set.of("USER"), 1L);
        CommonSecurityProperties foreignProps = new CommonSecurityProperties();
        foreignProps.setJwtSecret("a-totally-different-secret-key-of-32-bytes-x");
        foreignProps.setIssuer(props.getIssuer());
        AccessTokenService foreign = new AccessTokenService(foreignProps);
        assertThatThrownBy(() -> foreign.verify(issued.token(), 1L))
                .isInstanceOf(InvalidAccessTokenException.class)
                .extracting("errorCode")
                .isEqualTo(AuthErrorCode.TOKEN_INVALID);
    }
}