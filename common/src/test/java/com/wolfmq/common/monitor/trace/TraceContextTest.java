package com.wolfmq.common.monitor.trace;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceContextTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String SPAN_ID = "b7ad6b7169203331";

    @Test
    void of_missingId_returnsInvalid() {
        assertSame(TraceContext.INVALID, TraceContext.of(null, SPAN_ID, true));
        assertSame(TraceContext.INVALID, TraceContext.of(TRACE_ID, null, true));
        assertSame(TraceContext.INVALID, TraceContext.of(TRACE_ID, "", true));
        assertSame(TraceContext.INVALID, TraceContext.of("", SPAN_ID, true));
    }

    @Test
    void of_bothIds_returnsValid() {
        TraceContext context = TraceContext.of(TRACE_ID, SPAN_ID, true);
        assertTrue(context.isValid());
        assertEquals(TRACE_ID, context.getTraceId());
        assertEquals(SPAN_ID, context.getSpanId());
        assertTrue(context.isSampled());
    }

    @Test
    void invalid_isNotValid() {
        assertFalse(TraceContext.INVALID.isValid());
        assertEquals("", TraceContext.INVALID.getTraceId());
        assertEquals("", TraceContext.INVALID.getSpanId());
        assertFalse(TraceContext.INVALID.isSampled());
    }

    @Test
    void equals_sameIdsSameFlag_areEqual() {
        assertEquals(TraceContext.of(TRACE_ID, SPAN_ID, true), TraceContext.of(TRACE_ID, SPAN_ID, true));
        assertEquals(TraceContext.of(TRACE_ID, SPAN_ID, true).hashCode(),
            TraceContext.of(TRACE_ID, SPAN_ID, true).hashCode());
    }

    @Test
    void equals_differentFlag_areNotEqual() {
        assertNotEquals(TraceContext.of(TRACE_ID, SPAN_ID, true), TraceContext.of(TRACE_ID, SPAN_ID, false));
    }
}
