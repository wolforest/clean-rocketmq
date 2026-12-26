package com.wolfmq.common.monitor.trace.noop;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.propagator.NoopPropagator;
import com.wolfmq.common.monitor.trace.propagator.Propagator;

public class NoopTracer implements Tracer {
    public static final NoopTracer INSTANCE = new NoopTracer();

    private static final Propagator PROPAGATOR = NoopPropagator.INSTANCE;

    private boolean enabled = true;

    public NoopTracer() {
    }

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
        return NoopSpan.INSTANCE;
    }

    @Override
    public Span start(String spanName, TraceContext parent) {
        return NoopSpan.INSTANCE;
    }

    @Override
    public String inject(TraceContext context) {
        return PROPAGATOR.inject(context);
    }

    @Override
    public TraceContext extract(String... carriers) {
        return PROPAGATOR.extract(carriers);
    }
}
