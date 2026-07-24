package cn.heartisland.admin.config;

import cn.heartisland.admin.service.AdminService;
import cn.heartisland.admin.controller.AdminController;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.log.audit.TransactionalAuditService;
import cn.heartisland.common.security.password.PasswordHasher;
import cn.heartisland.common.security.token.ReauthTokenService;
import cn.heartisland.user.repository.UserRepository;
import cn.heartisland.user.service.RefreshSessionService;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.function.LongSupplier;

@AutoConfiguration
public class AdminConfiguration {
    @Bean
    LongSupplier adminIdGenerator() {
        return () -> DefaultIdentifierGenerator.getInstance().nextId(null);
    }

    @Bean
    AdminService adminService(JdbcTemplate jdbc, LongSupplier adminIdGenerator, UserRepository users,
                              PasswordHasher passwords, RefreshSessionService sessions,
                              ReauthTokenService reauth, TransactionalAuditService audit,
                              TraceContextView traceContext) {
        return new AdminService(jdbc, adminIdGenerator, users, passwords, sessions, reauth, audit, traceContext);
    }

    @Bean
    AdminController adminController(AdminService admin, TraceContextView traceContext) {
        return new AdminController(admin, traceContext);
    }
}
