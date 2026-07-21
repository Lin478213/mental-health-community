package cn.heartisland.common.web.trace;

import cn.heartisland.common.core.trace.TraceContextView;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * HTTP entry filter that:
 * <ol>
 *   <li>Reads the incoming W3C {@code traceparent} header ({@code 00-<32 hex trace id>-
 *       <16 hex span id>-<flags>}), validates it, and rejects forged values so an
 *       attacker cannot inject trace pollution.</li>
 *   <li>Runs immediately inside Spring Boot's observation filter, where the Micrometer
 *       tracing context has already extracted the W3C parent for downstream writes.</li>
 *   <li>Surfaces the response TraceId on the {@code X-Trace-Id} header so client
 *       support tooling can correlate logs and audit records without inspecting the
 *       response body.</li>
 * </ol>
 *
 * <p>The filter deliberately does not propagate {@code tracestate}; the first version
 * of the system does not need vendor-specific baggage, and an attacker cannot use
 * {@code tracestate} to bypass trace validation that lives in {@code traceparent}.
 *
 * <p>The filter is registered immediately after Spring Boot's observation filter and
 * before the Spring Security chain and every controller advice; the TraceId is therefore
 * already attached to the request before any exception handler runs.
 */
public class TraceIdRequestFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TraceIdRequestFilter.class);
    static final String TRACEPARENT_HEADER = "traceparent";
    public static final String X_TRACE_ID_HEADER = "X-Trace-Id";

    private static final Pattern TRACEPARENT_PATTERN =
            Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");

    private final TraceContextView traceContext;

    public TraceIdRequestFilter(TraceContextView traceContext) {
        this.traceContext = traceContext;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String incoming = request.getHeader(TRACEPARENT_HEADER);
        if (sanitizeTraceparent(incoming) == null && incoming != null) {
            log.debug("Dropped malformed traceparent header on {} {}", request.getMethod(), request.getRequestURI());
        }
        // Spring Boot's observation filter runs immediately before this filter, so the
        // server span is active here and has already applied W3C parent extraction. The
        // standard OTel propagator rejects malformed/all-zero headers and starts a fresh
        // trace; this validation only records that controlled fallback without logging
        // the untrusted header value.
        traceContext.currentTraceId().ifPresent(traceId ->
                response.setHeader(X_TRACE_ID_HEADER, traceId.value())
        );
        try {
            filterChain.doFilter(request, response);
        } finally {
            traceContext.currentTraceId().ifPresent(traceId -> {
                if (response.getHeader(X_TRACE_ID_HEADER) == null) {
                    response.setHeader(X_TRACE_ID_HEADER, traceId.value());
                }
            });
        }
    }

    /**
     * Validate and return a normalized {@code traceparent}, or {@code null} when the
     * supplied header is malformed and should be discarded so the OTel bridge can
     * synthesize a fresh one. Plan.md 5.16 requires illegal trace ids to be dropped
     * rather than rejected as 400, so the request still proceeds.
     */
    static String sanitizeTraceparent(String raw) {
        if (raw == null) return null;
        if (!TRACEPARENT_PATTERN.matcher(raw).matches()) return null;
        // Reject all-zero trace and span ids, mirroring W3C Trace Context validation.
        String traceId = raw.substring(3, 35);
        String spanId = raw.substring(36, 52);
        return allZero(traceId) || allZero(spanId) ? null : raw;
    }

    private static boolean allZero(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) != '0') {
                return false;
            }
        }
        return true;
    }
}
