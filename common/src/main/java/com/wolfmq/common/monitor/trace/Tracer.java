package com.wolfmq.common.monitor.trace;

import com.wolfmq.common.monitor.trace.utils.TracerFactory;

public interface Tracer {

    static Tracer instance() {
        return TracerFactory.getTracer();
    }

    void enable();

    void disable();

    boolean isEnabled();

    /** Starts a new root span: a fresh trace id, no parent. */
    Span start(String spanName);

    /**
     * Starts a span under {@code parent}. A null or invalid parent is the same as
     * {@link #start(String)}, so an ingress never has to branch.
     */
    Span start(String spanName, TraceContext parent);

    /**
     * Encodes a context into the carrier string (W3C traceparent).
     * Returns an empty string, never null, when there is nothing to propagate.
     */
    String inject(TraceContext context);

    /**
     * Decodes carrier strings; the first candidate that parses wins. Null, blank
     * and malformed candidates are skipped. If none parses, returns
     * {@link TraceContext#INVALID}; this never throws.
     */
    TraceContext extract(String... carriers);
}
