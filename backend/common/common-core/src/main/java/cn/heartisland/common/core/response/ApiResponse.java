package cn.heartisland.common.core.response;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.trace.TraceId;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public record ApiResponse<T>(
        String code,
        String message,
        T data,
        String traceId,
        Instant timestamp
) {
    public static final String SUCCESS_CODE = "OK";

    public ApiResponse {
        code = requireText(code, "code");
        message = Objects.requireNonNull(message, "message must not be null");
        traceId = TraceId.of(traceId).value();
        timestamp = Objects.requireNonNull(timestamp, "timestamp must not be null");
    }

    public static <T> ApiResponse<T> success(T data, TraceId traceId) {
        return success(data, traceId, Clock.systemUTC());
    }

    public static <T> ApiResponse<T> success(T data, TraceId traceId, Clock clock) {
        return new ApiResponse<>(SUCCESS_CODE, "成功", data, traceId.value(), clock.instant());
    }

    public static <T> ApiResponse<T> failure(ErrorCode error, TraceId traceId) {
        return failure(error, traceId, Clock.systemUTC());
    }

    public static <T> ApiResponse<T> failure(ErrorCode error, TraceId traceId, Clock clock) {
        Objects.requireNonNull(error, "error must not be null");
        return new ApiResponse<>(error.code(), error.message(), null, traceId.value(), clock.instant());
    }

    public boolean successful() {
        return SUCCESS_CODE.equals(code);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
