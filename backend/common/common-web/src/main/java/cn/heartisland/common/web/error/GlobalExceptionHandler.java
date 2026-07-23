package cn.heartisland.common.web.error;

import cn.heartisland.common.core.error.CommonErrorCode;
import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.response.ApiResponse;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import org.springframework.http.converter.HttpMessageNotReadableException;

import jakarta.validation.ConstraintViolationException;

import java.time.Clock;
import java.util.stream.Collectors;

/**
 * Single global @RestControllerAdvice for the modular monolith. Every exception that
 * reaches the controller layer produces an {@link ApiResponse} with a stable error code
 * and the current TraceId; production responses never include stack traces, internal
 * class names, SQL fragments, or absolute file paths. Detailed diagnostic info remains
 * in the application logs (which carry TraceId via MDC) and the immutable audit log.
 *
 * <p>The advice deliberately extends exceptions with handler methods rather than a generic
 * "catch Throwable" rule: each branch produces a deterministic code, message, and HTTP
 * status so contract tests cover every error type explicitly. The fallback
 * {@link #handleUnexpected(Exception)} is still required so a service failure cannot reach
 * the user raw, but it logs detailed stack at WARN and returns
 * {@link CommonErrorCode#INTERNAL_ERROR}.
 *
 * <p>Authentication and authorization failures raised by the Spring Security filter
 * chain remain the responsibility of the security entry point and access-denied handler;
 * this advice handles exceptions that reach the controller layer.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final TraceContextView traceContext;
    private final Clock clock;

    public GlobalExceptionHandler(TraceContextView traceContext, Clock clock) {
        this.traceContext = traceContext;
        this.clock = clock;
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex) {
        var code = ex.errorCode();
        HttpStatus status = httpStatusForBusinessCode(code.code());
        log.warn("Business exception: code={}, message={}", code.code(), ex.getMessage());
        return failure(code, status, ex.getMessage());
    }

    @ExceptionHandler(AuthorizationDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAuthorizationDenied(AuthorizationDeniedException ex) {
        log.warn("Method authorization denied: {}", ex.getMessage());
        return failure(CommonErrorCode.ACCESS_DENIED, HttpStatus.FORBIDDEN, ex.getMessage());
    }

    @ExceptionHandler(RateLimitedException.class)
    public ResponseEntity<ApiResponse<Void>> handleRateLimited(RateLimitedException ex, HttpServletResponse response) {
        long retryAfter = Math.max(ex.retryAfterSeconds(), 1L);
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        log.warn("Rate limited: code={}, retryAfter={}s", ex.errorCode().code(), retryAfter);
        return failure(ex.errorCode(), HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        log.warn("Validation failed: {}", details);
        return failure(CommonErrorCode.INVALID_ARGUMENT, HttpStatus.BAD_REQUEST, "请求参数不正确");
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException ex) {
        String details = ex.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + " " + v.getMessage())
                .collect(Collectors.joining("; "));
        log.warn("Constraint violation: {}", details);
        return failure(CommonErrorCode.INVALID_ARGUMENT, HttpStatus.BAD_REQUEST, "请求参数不正确");
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(Exception ex) {
        log.warn("Unreadable message: {}", ex.getMessage());
        return failure(CommonErrorCode.INVALID_ARGUMENT, HttpStatus.BAD_REQUEST, "请求参数不正确");
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<ApiResponse<Void>> handleNoHandler(Exception ex) {
        log.warn("No handler for request ({})", ex.getClass().getSimpleName());
        return failure(CommonErrorCode.RESOURCE_NOT_FOUND, HttpStatus.NOT_FOUND, "请求的内容不存在");
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgument(RuntimeException ex) {
        log.warn("Illegal argument/state: {}", ex.getMessage());
        return failure(CommonErrorCode.INVALID_ARGUMENT, HttpStatus.BAD_REQUEST, "请求参数不正确");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {
        // Stack trace is logged only — never written to the response body.
        log.error("Unexpected error", ex);
        return failure(CommonErrorCode.INTERNAL_ERROR, HttpStatus.INTERNAL_SERVER_ERROR, "服务暂时不可用，请稍后再试");
    }

    private String formatFieldError(FieldError error) {
        return error.getField() + " " + error.getDefaultMessage();
    }

    static HttpStatus httpStatusForBusinessCode(String code) {
        // Match the HTTP status embedded in the canonical "<PREFIX>-<HTTP_STATUS>-<SEQ>" format.
        if (code == null || !code.matches("[A-Z]+-[0-9]{3}-[0-9]{3}")) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
        try {
            int firstDash = code.indexOf('-');
            int secondDash = code.indexOf('-', firstDash + 1);
            int status = Integer.parseInt(code.substring(firstDash + 1, secondDash));
            return HttpStatus.valueOf(status);
        } catch (IllegalArgumentException ex) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }

    private ResponseEntity<ApiResponse<Void>> failure(ErrorCode error, HttpStatus status, String logDetails) {
        // TraceId may be unavailable in narrow test slices where tracing is disabled; in
        // that scenario we synthesize a one-off id so the response contract still holds
        // while the support tooling can correlate logs by following the synthesized id.
        TraceId traceId = traceContext.currentTraceId().orElseGet(TraceId::generate);
        if (logDetails != null) {
            log.warn("Failure {} -> {} (detail={})", error.code(), status.value(), logDetails);
        }
        ApiResponse<Void> body = ApiResponse.failure(error, traceId, clock);
        return ResponseEntity.status(status)
                .header("X-Trace-Id", traceId.value())
                .body(body);
    }
}
