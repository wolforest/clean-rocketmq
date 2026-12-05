package com.wolfmq.common.monitor.trace;

import com.wolfmq.common.monitor.context.Context;
import com.wolfmq.common.monitor.trace.utils.TracerFactory;

public interface Tracer {
    public static Tracer instance() {
        return TracerFactory.getTracer();
    }

    void enable();
    void disable();
    boolean isEnabled();

    void inject(Context context);
    Context extract(String traceId);

    // start trace with current TraceContext
    Span start(String spanName);
    // start trace with traceId
    Span start(String spanName, String traceId);
    // start trace with parent TraceContext
    Span start(String spanName, Context parent);
}
