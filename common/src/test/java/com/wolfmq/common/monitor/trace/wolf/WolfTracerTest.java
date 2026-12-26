package com.wolfmq.common.monitor.trace.wolf;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.export.InMemorySpanExporter;
import com.wolfmq.common.monitor.trace.export.SpanData;
import com.wolfmq.common.monitor.trace.noop.NoopSpan;
import com.wolfmq.common.monitor.trace.propagator.Propagator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WolfTracerTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String SPAN_ID = "b7ad6b7169203331";
    private static final String SAMPLED = "00-" + TRACE_ID + "-" + SPAN_ID + "-01";

    @Test
    void start_root_hasFreshIdsAndNoParent() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Span root = new WolfTracer(exporter).start("root");
        TraceContext context = root.context();

        assertTrue(context.isValid());
        assertTrue(context.getTraceId().matches("[0-9a-f]{32}"), context.getTraceId());
        assertTrue(context.getSpanId().matches("[0-9a-f]{16}"), context.getSpanId());
        assertTrue(context.isSampled());

        root.end();
        assertEquals("", exporter.getSpans().get(0).getParentSpanId());
    }

    @Test
    void start_child_inheritsTraceAndPointsAtParent() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Tracer tracer = new WolfTracer(exporter);

        Span parent = tracer.start("parent");
        Span child = tracer.start("child", parent.context());
        assertEquals(parent.context().getTraceId(), child.context().getTraceId());
        assertNotEquals(parent.context().getSpanId(), child.context().getSpanId());

        child.end();
        parent.end();

        SpanData childData = exporter.getSpans().get(0);
        assertEquals("child", childData.getName());
        assertEquals(parent.context().getSpanId(), childData.getParentSpanId());

        // an ended span's context is still a usable parent
        Span grandchild = tracer.start("grandchild", childData.getContext());
        assertEquals(parent.context().getTraceId(), grandchild.context().getTraceId());
        grandchild.end();
        assertEquals(child.context().getSpanId(),
            exporter.getSpans().get(2).getParentSpanId());
    }

    @Test
    void start_nullOrUnparsableParent_startsSeparateRoots() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Tracer tracer = new WolfTracer(exporter);

        Span fromNull = tracer.start("a", null);
        Span fromInvalid = tracer.start("b", TraceContext.INVALID);
        Span fromGarbage = tracer.start("c", tracer.extract("not a traceparent"));

        Set<String> traceIds = new HashSet<>();
        for (Span span : List.of(fromNull, fromInvalid, fromGarbage)) {
            assertTrue(span.context().isValid());
            assertTrue(span.context().getTraceId().matches("[0-9a-f]{32}"));
            span.end();
            traceIds.add(span.context().getTraceId());
        }
        assertEquals(3, traceIds.size());
        assertTrue(exporter.getSpans().stream().allMatch(s -> s.getParentSpanId().isEmpty()));
    }

    @Test
    void start_spanIdsDoNotRepeat() {
        Tracer tracer = new WolfTracer();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            TraceContext context = tracer.start("x").context();
            ids.add(context.getSpanId());
            ids.add(context.getTraceId());
        }
        assertEquals(20_000, ids.size());
    }

    @Test
    void start_disabled_returnsNoopSpan() {
        Tracer tracer = new WolfTracer();
        tracer.disable();
        assertSame(NoopSpan.INSTANCE, tracer.start("x"));
        assertSame(NoopSpan.INSTANCE, tracer.start("x", TraceContext.INVALID));
        tracer.enable();
        assertTrue(tracer.isEnabled());
        assertNotEquals(NoopSpan.INSTANCE, tracer.start("x"));
    }

    @Test
    void start_nullName_recordsEmptyName() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        new WolfTracer(exporter).start(null).end();
        assertEquals("", exporter.getSpans().get(0).getName());
    }

    @Test
    void injectExtract_delegateToW3CPropagator() {
        Tracer tracer = new WolfTracer();
        TraceContext context = TraceContext.of(TRACE_ID, SPAN_ID, true);
        assertEquals(SAMPLED, tracer.inject(context));
        assertEquals(context, tracer.extract(SAMPLED));
    }

    @Test
    void start_createdOnOneThreadEndedOnAnother() throws Exception {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Span span = new WolfTracer(exporter).start("across threads");
        span.attribute("k", "v");

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(span::end).get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, exporter.getSpans().size());
        assertEquals("across threads", exporter.getSpans().get(0).getName());
    }

    @Test
    void start_concurrentTree_everyChildFindsItsParent() throws Exception {
        int threads = 4;
        int perThread = 5_000;
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Tracer tracer = new WolfTracer(exporter);

        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(executor.submit(() -> {
                    for (int i = 0; i < perThread; i++) {
                        Span parent = tracer.start("parent");
                        try (Span child = tracer.start("child", parent.context())) {
                            child.attribute("attempt", i);
                        }
                        parent.end();
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        List<SpanData> spans = exporter.getSpans();
        assertEquals(threads * perThread * 2L, spans.size());

        Set<String> ids = new HashSet<>();
        for (SpanData span : spans) {
            ids.add(span.getContext().getTraceId() + "/" + span.getContext().getSpanId());
        }
        assertEquals(spans.size(), ids.size());

        long orphans = spans.stream()
            .filter(span -> !span.getParentSpanId().isEmpty())
            .filter(span -> !ids.contains(span.getContext().getTraceId() + "/" + span.getParentSpanId()))
            .count();
        assertEquals(0, orphans);

        long roots = spans.stream().filter(span -> span.getParentSpanId().isEmpty()).count();
        assertEquals((long) threads * perThread, roots);
    }

    @Test
    void tracer_customPropagator_replacesFormatWithoutTouchingTree() {
        Propagator stub = new Propagator() {
            @Override
            public Collection<String> fields() {
                return Set.of("x-correlation-id");
            }

            @Override
            public String inject(TraceContext context) {
                return context.isValid() ? "ctx=" + context.getTraceId() + ":" + context.getSpanId() : "";
            }

            @Override
            public TraceContext extract(String... carriers) {
                if (carriers == null) {
                    return TraceContext.INVALID;
                }
                for (String carrier : carriers) {
                    if (carrier == null || !carrier.startsWith("ctx=")) {
                        continue;
                    }
                    String[] parts = carrier.substring(4).split(":", 2);
                    if (parts.length == 2) {
                        return TraceContext.of(parts[0], parts[1], true);
                    }
                }
                return TraceContext.INVALID;
            }
        };

        InMemorySpanExporter exporter = new InMemorySpanExporter();
        Tracer tracer = new WolfTracer(stub, exporter);

        assertEquals("ctx=" + TRACE_ID + ":" + SPAN_ID,
            tracer.inject(TraceContext.of(TRACE_ID, SPAN_ID, true)));

        Span parent = tracer.start("parent");
        Span child = tracer.start("child", tracer.extract(tracer.inject(parent.context())));
        child.end();
        parent.end();

        assertEquals(2, exporter.getSpans().size());
        assertEquals(parent.context().getSpanId(), exporter.getSpans().get(0).getParentSpanId());
        assertEquals(parent.context().getTraceId(), exporter.getSpans().get(0).getContext().getTraceId());
    }
}
