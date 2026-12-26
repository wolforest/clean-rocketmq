package com.wolfmq.common.monitor.trace;

import java.util.Objects;
import lombok.Getter;

/**
 * Identity of one node in a trace: which trace it belongs to, which span it is, and
 * whether it is sampled.
 *
 * <p>Immutable and safe to share across threads. It is the only thing a child span
 * needs from its parent, so it doubles as the value that travels through carriers.
 */
@Getter
public final class TraceContext {

    /** No identity: both ids are empty and {@link #isValid()} is false. */
    public static final TraceContext INVALID = new TraceContext("", "", false);

    /** 32 lowercase hex digits, empty when invalid. */
    private final String traceId;

    /** 16 lowercase hex digits, empty when invalid. */
    private final String spanId;

    private final boolean sampled;

    private TraceContext(String traceId, String spanId, boolean sampled) {
        this.traceId = traceId;
        this.spanId = spanId;
        this.sampled = sampled;
    }

    /**
     * Creates a context. A null or empty id yields {@link #INVALID}, so a malformed
     * value can never turn into a valid identity.
     */
    public static TraceContext of(String traceId, String spanId, boolean sampled) {
        if (traceId == null || traceId.isEmpty() || spanId == null || spanId.isEmpty()) {
            return INVALID;
        }
        return new TraceContext(traceId, spanId, sampled);
    }

    public boolean isValid() {
        return this != INVALID;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof TraceContext that)) {
            return false;
        }
        return sampled == that.sampled
            && traceId.equals(that.traceId)
            && spanId.equals(that.spanId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(traceId, spanId, sampled);
    }

    @Override
    public String toString() {
        return traceId + "/" + spanId;
    }
}
