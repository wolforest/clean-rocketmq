package com.wolfmq.common.monitor.trace.wolf;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.export.InMemorySpanExporter;
import com.wolfmq.common.monitor.trace.export.SpanData;
import com.wolfmq.common.monitor.trace.export.SpanExporter;
import com.wolfmq.common.monitor.trace.utils.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WolfSpanTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String SPAN_ID = "b7ad6b7169203331";

    @Test
    void attribute_stringAndLong_keepOrderAndOverwrite() {
        SpanData data = recorded(span -> span
            .attribute("topic", "order-created")
            .attribute("queueOffset", 1024L)
            .attribute("topic", "retry")
        );
        Map<String, Object> attributes = data.getAttributes();
        assertEquals(2, attributes.size());
        assertEquals("retry", attributes.get("topic"));
        assertEquals(1024L, attributes.get("queueOffset"));
        assertEquals(List.of("topic", "queueOffset"), new ArrayList<>(attributes.keySet()));
    }

    @Test
    void attribute_nullKeyOrValue_isIgnored() {
        SpanData data = recorded(span -> span
            .attribute(null, "v")
            .attribute("", "v")
            .attribute("k", (String) null)
            .attribute(null, 1L)
            .error((Throwable) null)
            .error((String) null)
        );
        assertTrue(data.getAttributes().isEmpty());
        assertEquals(Status.OK, data.getStatus());
    }

    @Test
    void error_throwable_recordsTypeMessageAndStatus() {
        SpanData data = recorded(span -> span.error(new IllegalStateException("boom")));
        assertEquals(Status.ERROR, data.getStatus());
        assertEquals(IllegalStateException.class.getName(), data.getAttributes().get("exception.type"));
        assertEquals("boom", data.getAttributes().get("exception.message"));
    }

    @Test
    void error_throwableWithoutMessage_recordsTypeOnly() {
        SpanData data = recorded(span -> span.error(new IllegalStateException()));
        assertTrue(data.getAttributes().containsKey("exception.type"));
        assertFalse(data.getAttributes().containsKey("exception.message"));
    }

    @Test
    void error_message_recordsBusinessError() {
        SpanData data = recorded(span -> span.error("ILLEGAL_MESSAGE_ID"));
        assertEquals(Status.ERROR, data.getStatus());
        assertEquals("ILLEGAL_MESSAGE_ID", data.getAttributes().get("error.message"));
    }

    @Test
    void error_firstWins() {
        SpanData data = recorded(span -> span
            .error("first")
            .error("second")
            .error(new IllegalStateException("third"))
        );
        assertEquals("first", data.getAttributes().get("error.message"));
        assertFalse(data.getAttributes().containsKey("exception.type"));
    }

    @Test
    void end_calledRepeatedly_exportsOnce() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Span span = new WolfTracer(exporter).start("once");
        span.end();
        span.end();
        span.close();
        assertEquals(1, exporter.getSpans().size());
    }

    @Test
    void end_withoutError_exportsOk() {
        assertEquals(Status.OK, recorded(Span::end).getStatus());
    }

    @Test
    void mutationsAfterEnd_areDropped() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Span span = new WolfTracer(exporter).start("closed");
        span.end();
        span.attribute("a", "b").error("late");
        span.end();

        assertEquals(1, exporter.getSpans().size());
        SpanData data = exporter.getSpans().get(0);
        assertTrue(data.getAttributes().isEmpty());
        assertEquals(Status.OK, data.getStatus());
    }

    @Test
    void close_endsTheSpan() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Tracer tracer = new WolfTracer(exporter);
        try (Span span = tracer.start("in try-with-resources")) {
            span.attribute("k", "v");
        }
        assertEquals(1, exporter.getSpans().size());
        assertEquals("in try-with-resources", exporter.getSpans().get(0).getName());
    }

    @Test
    void unsampled_parentContextPropagatesRecordsNothing() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Tracer tracer = new WolfTracer(exporter);

        Span span = tracer.start("child",
            tracer.extract("00-" + TRACE_ID + "-" + SPAN_ID + "-00"));
        assertFalse(span.isRecording());
        assertTrue(span.context().isValid());
        assertEquals(TRACE_ID, span.context().getTraceId());
        assertFalse(tracer.inject(span.context()).isEmpty());

        span.attribute("k", "v").error("x");
        span.end();
        assertTrue(exporter.getSpans().isEmpty());

        // its context is still a usable parent, and the unsampled decision
        // propagates down the whole chain (that is what the flag is for)
        Span grandchild = tracer.start("grandchild", span.context());
        assertEquals(TRACE_ID, grandchild.context().getTraceId());
        assertFalse(grandchild.isRecording());
        assertTrue(tracer.inject(grandchild.context()).endsWith("-00"));
    }

    @Test
    void exporterThrowing_doesNotBreakEnd() {
        InMemorySpanExporter healthy = new InMemorySpanExporter();
        SpanExporter broken = span -> {
            throw new RuntimeException("exporter down");
        };
        new WolfTracer(broken, healthy).start("resilient").end();
        assertEquals(1, healthy.getSpans().size());
    }

    @Test
    void limits_attributes32() {
        SpanData data = recorded(span -> {
            for (int i = 0; i < 100; i++) {
                span.attribute("k" + i, i);
            }
        });
        assertEquals(32, data.getAttributes().size());
        assertTrue(data.getAttributes().containsKey("k31"));
        assertFalse(data.getAttributes().containsKey("k32"));
    }

    @Test
    void overwriteExistingAttribute_doesNotCountAgainstLimit() {
        SpanData data = recorded(span -> {
            for (int i = 0; i < 32; i++) {
                span.attribute("k" + i, i);
            }
            span.attribute("k0", "again");
        });
        assertEquals("again", data.getAttributes().get("k0"));
    }

    @Test
    void startAndDuration_areRecorded() {
        long before = System.currentTimeMillis();
        SpanData data = recorded(span -> {
            sleep(5);
            span.end();
        });
        long after = System.currentTimeMillis();
        assertTrue(data.getStartEpochMillis() >= before && data.getStartEpochMillis() <= after);
        assertTrue(data.getDurationNanos() >= 4_000_000L, "duration " + data.getDurationNanos());
    }

    /** Ends the span through its callback and returns what the exporter received. */
    private static SpanData recorded(Consumer<Span> body) {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Span span = new WolfTracer(exporter).start("under test");
        body.accept(span);
        span.end();
        return exporter.getSpans().get(0);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
