package com.wolfmq.common.monitor.trace.propagator;

import com.wolfmq.common.monitor.trace.TraceContext;
import java.util.Collection;
import java.util.Set;

/**
 * W3C Trace Context {@code traceparent}:
 * {@code version-traceId-parentId-traceFlags}, for example
 * {@code 00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01}.
 *
 * <p>The key declared in {@link #fields()} is the one used in user properties.
 * The broker's own system slot keeps WolfMQ's {@code TRACE_CONTEXT} name from
 * {@code MessageConst}; that constant stays where it is.
 */
public final class W3CPropagator implements Propagator {

    public static final W3CPropagator INSTANCE = new W3CPropagator();

    /** The key OTel instrumentation uses in message user properties. */
    static final String TRACEPARENT = "traceparent";

    private static final Set<String> FIELDS = Set.of(TRACEPARENT);

    /** Length of a version 00 value. */
    static final int W3C_LENGTH = 55;

    /** Anything longer is rejected before it is parsed. */
    private static final int MAX_LENGTH = 256;

    private W3CPropagator() {
    }

    @Override
    public Collection<String> fields() {
        return FIELDS;
    }

    /** Returns an empty string when there is nothing to propagate. */
    @Override
    public String inject(TraceContext context) {
        if (context == null || !context.isValid()) {
            return "";
        }
        return "00-"
            + context.getTraceId() + "-"
            + context.getSpanId() + "-"
            + (context.isSampled() ? "01" : "00");
    }

    /**
     * The first candidate that parses wins. Uppercase hex is accepted and
     * normalized to lowercase; that is a deliberate leniency over the
     * specification, which only defines lowercase.
     */
    @Override
    public TraceContext extract(String... carriers) {
        if (carriers == null) {
            return TraceContext.INVALID;
        }
        for (String carrier : carriers) {
            TraceContext context = decode(carrier);
            if (context.isValid()) {
                return context;
            }
        }
        return TraceContext.INVALID;
    }

    /** Returns {@link TraceContext#INVALID} for anything that does not parse. */
    private static TraceContext decode(String carrier) {
        if (carrier == null || carrier.isEmpty() || carrier.length() > MAX_LENGTH) {
            return TraceContext.INVALID;
        }

        char versionHigh = carrier.charAt(0);
        char versionLow = carrier.charAt(1);
        if (!isHex(versionHigh) || !isHex(versionLow) || carrier.charAt(2) != '-') {
            return TraceContext.INVALID;
        }
        if (Character.toLowerCase(versionHigh) == 'f' && Character.toLowerCase(versionLow) == 'f') {
            return TraceContext.INVALID;
        }

        boolean currentVersion = versionHigh == '0' && versionLow == '0';
        if (carrier.length() < W3C_LENGTH || (currentVersion && carrier.length() != W3C_LENGTH)) {
            return TraceContext.INVALID;
        }
        // After trace-flags there is either the end of the value or the next field
        // of a higher version.
        if (carrier.length() > W3C_LENGTH && carrier.charAt(W3C_LENGTH) != '-') {
            return TraceContext.INVALID;
        }
        if (carrier.charAt(35) != '-' || carrier.charAt(52) != '-') {
            return TraceContext.INVALID;
        }

        String traceId = lowerHex(carrier, 3, 35);
        String parentId = lowerHex(carrier, 36, 52);
        String flags = lowerHex(carrier, 53, 55);
        if (traceId == null || parentId == null || flags == null) {
            return TraceContext.INVALID;
        }
        if (isAllZero(traceId) || isAllZero(parentId)) {
            return TraceContext.INVALID;
        }

        boolean sampled = (hexValue(flags.charAt(1)) & 1) == 1;
        return TraceContext.of(traceId, parentId, sampled);
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9')
            || (c >= 'a' && c <= 'f')
            || (c >= 'A' && c <= 'F');
    }

    private static int hexValue(char c) {
        if (c <= '9') {
            return c - '0';
        }
        return Character.toLowerCase(c) - 'a' + 10;
    }

    /** Lowercase copy of the hex digits in [from, to), null when any of them is not hex. */
    private static String lowerHex(String carrier, int from, int to) {
        char[] chars = new char[to - from];
        for (int i = from; i < to; i++) {
            char c = carrier.charAt(i);
            if (!isHex(c)) {
                return null;
            }
            chars[i - from] = Character.toLowerCase(c);
        }
        return new String(chars);
    }

    private static boolean isAllZero(String hex) {
        for (int i = 0; i < hex.length(); i++) {
            if (hex.charAt(i) != '0') {
                return false;
            }
        }
        return true;
    }
}
