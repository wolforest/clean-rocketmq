package com.wolfmq.common.monitor.trace.wolf;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.export.SpanExporter;
import com.wolfmq.common.monitor.trace.noop.NoopSpan;
import com.wolfmq.common.monitor.trace.propagator.Propagator;
import com.wolfmq.common.monitor.trace.propagator.W3CPropagator;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class WolfTracer implements Tracer {
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final List<SpanExporter> exporters;
    private final Propagator propagator;
    private volatile boolean enabled = true;

    public WolfTracer() {
        this(W3CPropagator.INSTANCE);
    }

    public WolfTracer(SpanExporter... exporters) {
        this(W3CPropagator.INSTANCE, exporters);
    }

    public WolfTracer(List<SpanExporter> exporters) {
        this(W3CPropagator.INSTANCE,
            exporters == null ? new SpanExporter[0] : exporters.toArray(new SpanExporter[0]));
    }

    /** A custom propagator replaces the wire format; tracing itself is unaffected. */
    public WolfTracer(Propagator propagator, SpanExporter... exporters) {
        this.propagator = propagator == null ? W3CPropagator.INSTANCE : propagator;
        this.exporters = exporters == null ? List.of() : List.copyOf(Arrays.asList(exporters));
    }

    @Override
    public void enable() {
        enabled = true;
    }

    @Override
    public void disable() {
        enabled = false;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public Span start(String spanName) {
        return start(spanName, TraceContext.INVALID);
    }

    @Override
    public Span start(String spanName, TraceContext parent) {
        if (!enabled) {
            return NoopSpan.INSTANCE;
        }

        TraceContext p = parent == null ? TraceContext.INVALID : parent;
        String traceId;
        String parentSpanId;
        boolean sampled;
        if (p.isValid()) {
            traceId = p.getTraceId();
            parentSpanId = p.getSpanId();
            sampled = p.isSampled();
        } else {
            traceId = newTraceId();
            parentSpanId = "";
            sampled = true;
        }

        TraceContext context = TraceContext.of(traceId, newSpanId(), sampled);
        return new WolfSpan(spanName, context, parentSpanId, exporters);
    }

    @Override
    public String inject(TraceContext context) {
        return propagator.inject(context);
    }

    @Override
    public TraceContext extract(String... carriers) {
        return propagator.extract(carriers);
    }

    private static String newTraceId() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long high = random.nextLong();
        long low = random.nextLong();
        if (high == 0 && low == 0) {
            low = 1; // all zeros is the invalid trace id
        }
        return toHex(high) + toHex(low);
    }

    private static String newSpanId() {
        long id = ThreadLocalRandom.current().nextLong();
        return toHex(id == 0 ? 1 : id); // all zeros is the invalid span id
    }

    private static String toHex(long value) {
        char[] chars = new char[16];
        for (int i = 15; i >= 0; i--) {
            chars[i] = HEX[(int) (value & 0xFL)];
            value >>>= 4;
        }
        return new String(chars);
    }
}
