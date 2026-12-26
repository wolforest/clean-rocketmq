package com.wolfmq.common.monitor.trace.propagator;

import com.wolfmq.common.monitor.trace.TraceContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoopPropagatorTest {

    private final NoopPropagator propagator = NoopPropagator.INSTANCE;

    @Test
    void fields_isEmpty() {
        assertTrue(propagator.fields().isEmpty());
    }

    @Test
    void inject_returnsEmpty_evenForValidContext() {
        assertEquals("", propagator.inject(TraceContext.of(
            "0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331", true)));
    }

    @Test
    void extract_returnsInvalid_evenForValidCarrier() {
        assertFalse(propagator.extract(
            "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01").isValid());
    }
}
