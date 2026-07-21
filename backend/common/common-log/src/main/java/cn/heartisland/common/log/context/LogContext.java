package cn.heartisland.common.log.context;

import org.slf4j.MDC;

import java.util.Collection;

public final class LogContext implements AutoCloseable {
    private final String previousUserId;
    private final String previousRoles;

    private LogContext(String userId, Collection<String> roles) {
        previousUserId = MDC.get("userId");
        previousRoles = MDC.get("roles");
        MDC.put("userId", userId);
        MDC.put("roles", String.join(",", roles));
    }

    public static LogContext open(long userId, Collection<String> roles) {
        return new LogContext(Long.toString(userId), roles);
    }

    @Override
    public void close() {
        restore("userId", previousUserId);
        restore("roles", previousRoles);
    }

    private static void restore(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }
}
