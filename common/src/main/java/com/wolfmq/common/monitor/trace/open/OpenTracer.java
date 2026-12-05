package com.wolfmq.common.monitor.trace.open;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.context.Context;
import com.wolfmq.common.monitor.trace.Tracer;

public class OpenTracer implements Tracer {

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
    public void inject(Context context) {

    }

    @Override
    public Context extract(String traceId) {
        return null;
    }

    @Override
    public Span start(String spanName) {
        return null;
    }

    @Override
    public Span start(String spanName, String traceId) {
        return null;
    }

    @Override
    public Span start(String spanName, Context parent) {
        return null;
    }
}
