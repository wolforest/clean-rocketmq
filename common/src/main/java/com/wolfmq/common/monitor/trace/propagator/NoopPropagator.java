package com.wolfmq.common.monitor.trace.propagator;

import com.wolfmq.common.monitor.trace.TraceContext;
import java.util.Collection;
import java.util.Set;

public final class NoopPropagator implements Propagator {
    public static final NoopPropagator INSTANCE = new NoopPropagator();

    private NoopPropagator() {
    }

    @Override
    public Collection<String> fields() {
        return Set.of();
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
