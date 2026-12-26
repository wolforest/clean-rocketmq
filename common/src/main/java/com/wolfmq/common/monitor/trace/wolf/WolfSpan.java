package com.wolfmq.common.monitor.trace.wolf;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.export.SpanData;
import com.wolfmq.common.monitor.trace.export.SpanExporter;
import com.wolfmq.common.monitor.trace.utils.Status;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public class WolfSpan implements Span {
    static final int MAX_ATTRIBUTES = 32;

    static final String EXCEPTION_TYPE = "exception.type";
    static final String EXCEPTION_MESSAGE = "exception.message";
    static final String ERROR_MESSAGE = "error.message";

    private final List<SpanExporter> exporters;
    private final String name;

    /** This span's own identity. */
    private final TraceContext context;

    /** The parent's span id, empty for a root. */
    private final String parentSpanId;

    /** A span with a valid but unsampled context propagates and records nothing. */
    private final boolean recording;

    private final long startEpochMillis;
    private final long startNanos;

    private Map<String, Object> attributes;
    private Status status = Status.UNSET;

    /** Guards the hand-off to the exporters, so a double end exports once. */
    private final AtomicBoolean ended = new AtomicBoolean();

    WolfSpan(String name, TraceContext context, String parentSpanId, List<SpanExporter> exporters) {
        this.name = name == null ? "" : name;
        this.context = context;
        this.parentSpanId = parentSpanId;
        this.exporters = exporters;
        this.recording = context.isSampled();
        this.startEpochMillis = System.currentTimeMillis();
        this.startNanos = System.nanoTime();
    }

    @Override
    public TraceContext context() {
        return context;
    }

    @Override
    public boolean isRecording() {
        return recording;
    }

    @Override
    public Span attribute(String key, String value) {
        if (key == null || key.isEmpty() || value == null) {
            return this;
        }
        return putAttribute(key, value);
    }

    @Override
    public Span attribute(String key, long value) {
        if (key == null || key.isEmpty()) {
            return this;
        }
        return putAttribute(key, value);
    }

    @Override
    public Span error(Throwable throwable) {
        if (throwable == null || !acceptsData()) {
            return this;
        }
        if (status == Status.ERROR) {
            return this; // the first error is the root cause
        }
        putAttribute(EXCEPTION_TYPE, throwable.getClass().getName());
        if (throwable.getMessage() != null) {
            putAttribute(EXCEPTION_MESSAGE, throwable.getMessage());
        }
        status = Status.ERROR;
        return this;
    }

    @Override
    public Span error(String message) {
        if (message == null || !acceptsData()) {
            return this;
        }
        if (status == Status.ERROR) {
            return this; // the first error is the root cause
        }
        if (!message.isEmpty()) {
            putAttribute(ERROR_MESSAGE, message);
        }
        status = Status.ERROR;
        return this;
    }

    @Override
    public void end() {
        if (!recording || !ended.compareAndSet(false, true)) {
            return;
        }
        if (exporters.isEmpty()) {
            return;
        }

        SpanData data = new SpanData(
            name,
            context,
            parentSpanId,
            status == Status.ERROR ? Status.ERROR : Status.OK,
            startEpochMillis,
            System.nanoTime() - startNanos,
            attributes == null ? Map.of() : attributes
        );
        for (SpanExporter exporter : exporters) {
            try {
                exporter.export(data);
            } catch (Throwable ignored) {
                // telemetry never breaks the message path
            }
        }
    }

    @Override
    public void close() {
        end();
    }

    private Span putAttribute(String key, Object value) {
        if (!acceptsData()) {
            return this;
        }
        if (attributes == null) {
            attributes = new LinkedHashMap<>();
        }
        if (attributes.size() >= MAX_ATTRIBUTES && !attributes.containsKey(key)) {
            return this;
        }
        attributes.put(key, value);
        return this;
    }

    private boolean acceptsData() {
        return recording && !ended.get();
    }
}
