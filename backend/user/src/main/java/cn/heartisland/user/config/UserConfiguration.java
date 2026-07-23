package cn.heartisland.user.config;

import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.user.repository.JdbcUserRepository;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.service.UserAccountService;
import cn.heartisland.user.session.JdbcRefreshSessionRepository;
import cn.heartisland.user.session.RefreshSessionRepository;
import cn.heartisland.user.session.RefreshSessionService;
import cn.heartisland.user.web.AuthController;
import cn.heartisland.user.web.UserProfileController;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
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
    TokenVersionResolver tokenVersionResolver(UserRepository users) {
        return userId -> users.findById(userId)
                .map(user -> new TokenVersionResolver.Snapshot(user.tokenVersion(), user.roles(), user.enabled()))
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
                                          RefreshSessionService sessions) {
        return new UserAccountService(users, passwordHasher, accessTokens, userIdGenerator, sessions);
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
}
