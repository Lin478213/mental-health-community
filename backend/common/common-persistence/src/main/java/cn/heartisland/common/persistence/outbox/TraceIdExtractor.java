package cn.heartisland.common.persistence.outbox;

/**
 * Helper that pulls the 32 character W3C trace id out of a {@code traceparent} value:
 * {@code 00-<32 hex trace id>-<16 hex span id>-01}. Returns {@code null} when the input
 * is malformed so callers can keep {@code last_error_trace_id} NULL instead of storing
 * partial data.
 */
final class TraceIdExtractor {

    private TraceIdExtractor() {}

    static String fromTraceparent(String traceparent) {
        if (traceparent == null || traceparent.length() < 55) {
            return null;
        }
        String part = traceparent.substring(3, 35);
        return part.matches("[0-9a-f]{32}") ? part : null;
    }
}