package com.wolfmq.common.monitor.trace.open;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.Tracer;

/**
 * Placeholder for a future OpenTelemetry binding; behaves like the no-op tracer.
 */
public class OpenTracer implements Tracer {
    public static final OpenTracer INSTANCE = new OpenTracer();

    private boolean enabled = true;

    @Override
    public void enable() {
        enabled = true;
    }

    @Override
    public void disable() {
        enabled = false;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public Span start(String spanName) {
        return OpenSpan.INSTANCE;
    }

    @Override
    public Span start(String spanName, TraceContext parent) {
        return OpenSpan.INSTANCE;
    }

    @Override
    public String inject(TraceContext context) {
        return "";
    }

    @Override
    public TraceContext extract(String... carriers) {
        return TraceContext.INVALID;
    }
}
