package com.wolfmq.common.monitor.trace.noop;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoopTracerTest {

    private final NoopTracer tracer = NoopTracer.INSTANCE;

    @Test
    void start_alwaysReturnsTheSharedNoopSpan() {
        assertSame(NoopSpan.INSTANCE, tracer.start("x"));
        assertSame(NoopSpan.INSTANCE, tracer.start("x", TraceContext.INVALID));
    }

    @Test
    void fluentChain_neverReturnsNull() {
        Span span = NoopTracer.INSTANCE.start("x");
        assertSame(span, span.attribute("k", "v").attribute("n", 1L).error("x"));
        assertSame(span, span.error(new RuntimeException()));
        span.end();
        span.close();
    }

    @Test
    void context_isInvalidAndNotRecording() {
        Span span = tracer.start("x");
        assertFalse(span.context().isValid());
        assertFalse(span.isRecording());
    }

    @Test
    void injectExtract_neverSeeTheWire() {
        assertEquals("", tracer.inject(TraceContext.of(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", true)));
        assertFalse(tracer.extract(
            "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01").isValid());
    }

    @Test
    void toggle_isVisibleViaIsEnabled() {
        tracer.disable();
        assertFalse(tracer.isEnabled());
        tracer.enable();
        assertTrue(tracer.isEnabled());
    }
}
