package com.wolfmq.common.monitor.trace.propagator;

import com.wolfmq.common.monitor.trace.TraceContext;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class W3CPropagatorTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String SPAN_ID = "b7ad6b7169203331";
    private static final String SAMPLED = "00-" + TRACE_ID + "-" + SPAN_ID + "-01";
    private static final String OTHER = "00-5f0a1b2c3d4e5f60718293a4b5c6d7e8-0123456789abcdef-01";

    private final W3CPropagator propagator = W3CPropagator.INSTANCE;

    @Test
    void fields_declaresOnlyTraceparent() {
        assertEquals(Set.of("traceparent"), propagator.fields());
        assertThrows(UnsupportedOperationException.class, () -> propagator.fields().add("x"));
    }

    @Test
    void extract_validSampled_returnsContext() {
        TraceContext context = propagator.extract(SAMPLED);
        assertTrue(context.isValid());
        assertEquals(TRACE_ID, context.getTraceId());
        assertEquals(SPAN_ID, context.getSpanId());
        assertTrue(context.isSampled());
    }

    @Test
    void extract_unsampledFlag_isValidButNotSampled() {
        TraceContext context = propagator.extract("00-" + TRACE_ID + "-" + SPAN_ID + "-00");
        assertTrue(context.isValid());
        assertFalse(context.isSampled());
    }

    @Test
    void extract_onlyLowestFlagBitMeansSampled() {
        assertFalse(propagator.extract("00-" + TRACE_ID + "-" + SPAN_ID + "-02").isSampled());
        assertTrue(propagator.extract("00-" + TRACE_ID + "-" + SPAN_ID + "-03").isSampled());
        assertTrue(propagator.extract("00-" + TRACE_ID + "-" + SPAN_ID + "-ff").isValid());
    }

    @Test
    void extract_nullEmptyBlank_returnsInvalid() {
        assertSame(TraceContext.INVALID, propagator.extract(null));
        assertSame(TraceContext.INVALID, propagator.extract(""));
        assertSame(TraceContext.INVALID, propagator.extract("   "));
    }

    @Test
    void extract_allZeroIds_returnsInvalid() {
        assertFalse(propagator.extract("00-00000000000000000000000000000000-" + SPAN_ID + "-01").isValid());
        assertFalse(propagator.extract("00-" + TRACE_ID + "-0000000000000000-01").isValid());
    }

    @Test
    void extract_versionFf_returnsInvalid() {
        assertFalse(propagator.extract("ff-" + TRACE_ID + "-" + SPAN_ID + "-01").isValid());
        assertFalse(propagator.extract("FF-" + TRACE_ID + "-" + SPAN_ID + "-01").isValid());
    }

    @Test
    void extract_higherVersion_parsesFirstFourFields() {
        assertTrue(propagator.extract("01-" + TRACE_ID + "-" + SPAN_ID + "-01").isValid());
        TraceContext withExtra = propagator.extract("01-" + TRACE_ID + "-" + SPAN_ID + "-01-extra-field");
        assertTrue(withExtra.isValid());
        assertEquals(SPAN_ID, withExtra.getSpanId());

        assertFalse(propagator.extract("01-" + TRACE_ID + "-" + SPAN_ID + "-01x").isValid());
        assertFalse(propagator.extract("01-" + TRACE_ID + "-" + SPAN_ID).isValid());
    }

    @Test
    void extract_version00_rejectsWrongShape() {
        assertFalse(propagator.extract(SAMPLED + "-extra").isValid());
        assertFalse(propagator.extract("00-" + TRACE_ID + "-b7ad6b71692033-01").isValid());
        assertFalse(propagator.extract("00-" + TRACE_ID + "-" + SPAN_ID + "1-01").isValid());
        assertFalse(propagator.extract(SAMPLED.substring(1)).isValid());
        assertFalse(propagator.extract(SAMPLED.substring(0, 35) + "x" + SAMPLED.substring(36)).isValid());
    }

    @Test
    void extract_whitespaceOrNonHex_returnsInvalid() {
        assertFalse(propagator.extract(" " + SAMPLED).isValid());
        assertFalse(propagator.extract(SAMPLED + " ").isValid());
        assertFalse(propagator.extract(SAMPLED + "\n").isValid());
        assertFalse(propagator.extract("00-" + TRACE_ID + "-" + SPAN_ID + "-0x").isValid());
        assertFalse(propagator.extract("00-" + TRACE_ID.substring(0, 31) + "g-" + SPAN_ID + "-01").isValid());
    }

    @Test
    void extract_uppercaseHex_acceptsAndNormalizesToLowercase() {
        TraceContext context = propagator.extract(SAMPLED.toUpperCase());
        assertTrue(context.isValid());
        assertEquals(TRACE_ID, context.getTraceId());
        assertEquals(SPAN_ID, context.getSpanId());
    }

    @Test
    void extract_oversized_returnsInvalidWithoutParsing() {
        assertSame(TraceContext.INVALID, propagator.extract("a".repeat(257)));
        assertSame(TraceContext.INVALID, propagator.extract("a".repeat(1_000_000)));
        assertSame(TraceContext.INVALID, propagator.extract(SAMPLED + "-" + "a".repeat(200)));
    }

    @Test
    void extract_firstParsesWins() {
        assertEquals(TRACE_ID, propagator.extract(SAMPLED, OTHER).getTraceId());
        assertEquals("0123456789abcdef", propagator.extract("garbage", OTHER).getSpanId());
        assertEquals(TRACE_ID, propagator.extract(null, "", "  ", SAMPLED).getTraceId());
    }

    @Test
    void extract_nothingUsable_returnsInvalid() {
        assertSame(TraceContext.INVALID, propagator.extract());
        assertSame(TraceContext.INVALID, propagator.extract((String[]) null));
        assertSame(TraceContext.INVALID, propagator.extract("junk", ""));
    }

    @Test
    void inject_invalidContext_returnsEmpty() {
        assertEquals("", propagator.inject(TraceContext.INVALID));
        assertEquals("", propagator.inject(null));
        assertEquals("", propagator.inject(propagator.extract("garbage")));
    }

    @Test
    void roundTrip_isStable() {
        for (boolean sampled : new boolean[] {true, false}) {
            TraceContext context = TraceContext.of(TRACE_ID, SPAN_ID, sampled);
            assertEquals(context, propagator.extract(propagator.inject(context)));
        }
    }

    @Test
    void inject_afterExtract_isTheCanonicalForm() {
        String input = "00-" + TRACE_ID.toUpperCase() + "-" + SPAN_ID.toUpperCase() + "-01";
        assertNotEquals(input, SAMPLED);
        assertEquals(SAMPLED, propagator.inject(propagator.extract(input)));
    }
}
