package cn.heartisland.common.log.sanitize;

import java.util.Set;

public final class SensitiveValueSanitizer {
    private static final Set<String> SENSITIVE_KEYS = Set.of("password", "token", "authorization", "cookie", "message", "content", "credential");
    public static final String REDACTED = "[REDACTED]";

    public String sanitize(String key, Object value) {
        String normalized = key == null ? "" : key.toLowerCase();
        return SENSITIVE_KEYS.stream().anyMatch(normalized::contains) ? REDACTED : String.valueOf(value);
    }
}
