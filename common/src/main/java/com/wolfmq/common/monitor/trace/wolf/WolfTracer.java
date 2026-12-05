package com.wolfmq.common.monitor.trace.wolf;

import com.wolfmq.common.monitor.context.ContextPropagator;
import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.context.Context;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.noop.NoopSpan;

public class WolfTracer implements Tracer {
    private final ContextPropagator propagator;
    private boolean enabled = true;

    public WolfTracer() {
        propagator = new ContextPropagator();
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
    public void inject(Context context) {
        propagator.register(context);
    }

    @Override
    public Context extract(String traceId) {
        return propagator.getByTraceId(traceId);
    }

    @Override
    public Span start(String spanName) {
        return start(spanName, propagator.getCurrent());
    }

    @Override
    public Span start(String spanName, String traceId) {
        return start(spanName, propagator.getByTraceId(traceId));
    }

    @Override
    public Span start(String spanName, Context parent) {
        if (!enabled) {
            return NoopSpan.INSTANCE;
        }

        return new WolfSpan(parent).start(spanName);
    }
}
