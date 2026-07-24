package cn.heartisland.user.config;

import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.security.auth.AuthenticatedRequestPolicy;
import cn.heartisland.common.security.bootstrap.BootstrapSuperAdmin;
import cn.heartisland.common.security.bootstrap.SuperAdminBootstrapProbe;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.user.repository.JdbcUserRepository;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.repository.JdbcVolunteerApplicationRepository;
import cn.heartisland.user.repository.VolunteerApplicationRepository;
import cn.heartisland.user.service.UserAccountService;
import cn.heartisland.user.service.VolunteerApplicationService;
import cn.heartisland.user.repository.JdbcRefreshSessionRepository;
import cn.heartisland.user.repository.RefreshSessionRepository;
import cn.heartisland.user.service.RefreshSessionService;
import cn.heartisland.user.controller.AuthController;
import cn.heartisland.user.controller.AdminUserController;
import cn.heartisland.user.controller.UserProfileController;
import cn.heartisland.user.controller.VolunteerApplicationController;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
@EnableMethodSecurity
public class UserConfiguration {
    @Bean
    LongSupplier userIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    UserRepository userRepository(JdbcTemplate jdbcTemplate, TraceContextView traceContext,
                                  LongSupplier userIdGenerator) {
        return new JdbcUserRepository(jdbcTemplate, traceContext, userIdGenerator);
    }

    @Bean
    VolunteerApplicationRepository volunteerApplicationRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcVolunteerApplicationRepository(jdbcTemplate);
    }

    @Bean
    TokenVersionResolver tokenVersionResolver(UserRepository users) {
        return userId -> users.findById(userId)
                .map(user -> new TokenVersionResolver.Snapshot(user.tokenVersion(), user.roles(), user.enabled(),
                        user.mustChangePassword()))
                .orElseGet(TokenVersionResolver::unknown);
    }

    @Bean
    RefreshSessionRepository refreshSessionRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcRefreshSessionRepository(jdbcTemplate);
    }

    @Bean
    RefreshSessionService refreshSessionService(RefreshSessionRepository sessions, UserRepository users,
                                                cn.heartisland.common.security.token.RefreshTokenService tokens,
                                                LongSupplier userIdGenerator) {
        return new RefreshSessionService(sessions, users, tokens, userIdGenerator);
    }

    @Bean
    UserAccountService userAccountService(UserRepository users, PasswordHasher passwordHasher,
                                          AccessTokenService accessTokens, LongSupplier userIdGenerator,
                                          RefreshSessionService sessions, TransactionalAuditService auditService,
                                          TraceContextView traceContext) {
        return new UserAccountService(users, passwordHasher, accessTokens, userIdGenerator, sessions, auditService,
                traceContext);
    }

    @Bean
    AuthController authController(UserAccountService accounts, RefreshSessionService sessions,
                                  TraceContextView traceContext,
                                  cn.heartisland.common.web.config.CommonWebProperties webProperties) {
        return new AuthController(accounts, sessions, traceContext, webProperties);
    }

    @Bean
    UserProfileController userProfileController(UserAccountService accounts, TraceContextView traceContext) {
        return new UserProfileController(accounts, traceContext);
    }

    @Bean
    AdminUserController adminUserController(UserAccountService accounts, VolunteerApplicationService volunteerApplications,
                                            TraceContextView traceContext) {
        return new AdminUserController(accounts, volunteerApplications, traceContext);
    }

    @Bean
    VolunteerApplicationService volunteerApplicationService(VolunteerApplicationRepository applications,
                                                            UserRepository users, LongSupplier userIdGenerator,
                                                            TransactionalAuditService auditService,
                                                            TraceContextView traceContext) {
        return new VolunteerApplicationService(applications, users, userIdGenerator, auditService, traceContext);
    }

    @Bean
    VolunteerApplicationController volunteerApplicationController(VolunteerApplicationService applications,
                                                                   TraceContextView traceContext) {
        return new VolunteerApplicationController(applications, traceContext);
    }

    @Bean
    AuthenticatedRequestPolicy mustChangePasswordPolicy() {
        return new AuthenticatedRequestPolicy() {
            @Override
            public boolean permits(cn.heartisland.common.security.auth.AuthenticatedUser user,
                                   jakarta.servlet.http.HttpServletRequest request) {
                return !user.mustChangePassword()
                        || ("POST".equals(request.getMethod()) && "/api/users/me/password".equals(request.getRequestURI()))
                        || ("POST".equals(request.getMethod()) && "/api/auth/logout".equals(request.getRequestURI()));
            }

            @Override
            public cn.heartisland.common.core.error.ErrorCode denialErrorCode() {
                return cn.heartisland.common.security.AuthErrorCode.MUST_CHANGE_PASSWORD;
            }
        };
    }

    @Bean
    @ConditionalOnProperty(prefix = "heart-island.security.bootstrap.super-admin", name = {"email", "password"})
    BootstrapSuperAdmin bootstrapSuperAdmin(
            @Value("${heart-island.security.bootstrap.super-admin.email}") String email,
            @Value("${heart-island.security.bootstrap.super-admin.password}") String password) {
        return new BootstrapSuperAdmin(email, password);
    }

    @Bean
    SuperAdminBootstrapProbe superAdminBootstrapProbe(UserAccountService accounts) {
        return accounts::bootstrapSuperAdmin;
    }
}
