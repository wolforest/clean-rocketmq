package com.wolfmq.common.monitor.trace.open;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;

/**
 * Placeholder for a future OpenTelemetry binding; behaves like the no-op span.
 * The binding itself is not part of this module.
 */
public class OpenSpan implements Span {
    public static final OpenSpan INSTANCE = new OpenSpan();

    @Override
    public TraceContext context() {
        return TraceContext.INVALID;
    }

    @Override
    public boolean isRecording() {
        return false;
    }

    @Override
    public Span attribute(String key, String value) {
        return this;
    }

    @Override
    public Span attribute(String key, long value) {
        return this;
    }

    @Override
    public Span error(Throwable throwable) {
        return this;
    }

    @Override
    public Span error(String message) {
        return this;
    }

    @Override
    public void end() {
    }

    @Override
    public void close() {
    }
}
