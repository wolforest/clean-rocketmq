package com.wolfmq.common.monitor.trace.utils;

import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.noop.NoopTracer;

public class TracerFactory {
    private static Tracer INSTANCE;

    public static Tracer getTracer() {
        if (INSTANCE != null) {
            return INSTANCE;
        }

        return NoopTracer.INSTANCE;
    }

    public static void setTracer(Tracer tracer) {
        INSTANCE = tracer;
    }
}
