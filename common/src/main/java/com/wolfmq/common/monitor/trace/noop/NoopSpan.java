package com.wolfmq.common.monitor.trace.noop;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;

public final class NoopSpan implements Span {
    public static final NoopSpan INSTANCE = new NoopSpan();

    private NoopSpan() {
    }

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
