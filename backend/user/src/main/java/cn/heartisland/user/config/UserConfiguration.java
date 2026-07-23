package cn.heartisland.user.config;

import cn.heartisland.common.security.auth.TokenVersionResolver;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.AccessTokenService;
import cn.heartisland.user.repository.JdbcUserRepository;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.service.UserAccountService;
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
    UserAccountService userAccountService(UserRepository users, PasswordHasher passwordHasher,
                                          AccessTokenService accessTokens, LongSupplier userIdGenerator) {
        return new UserAccountService(users, passwordHasher, accessTokens, userIdGenerator);
    }
}
