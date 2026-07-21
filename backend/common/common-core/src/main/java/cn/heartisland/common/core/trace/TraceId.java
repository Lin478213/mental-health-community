package cn.heartisland.common.core.trace;

import java.security.SecureRandom;
import java.util.HexFormat;

public record TraceId(String value) {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    public TraceId {
        if (value == null || !value.matches("[0-9a-f]{32}") || value.chars().allMatch(character -> character == '0')) {
            throw new IllegalArgumentException("traceId must be 32 lowercase hexadecimal characters and not all zero");
        }
    }

    public static TraceId of(String value) {
        return new TraceId(value);
    }

    public static TraceId generate() {
        byte[] bytes = new byte[16];
        do {
            RANDOM.nextBytes(bytes);
        } while (allZero(bytes));
        return new TraceId(HEX.formatHex(bytes));
    }

    private static boolean allZero(byte[] bytes) {
        for (byte value : bytes) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }
}
