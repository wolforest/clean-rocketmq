package com.wolfmq.common.monitor.trace.export;

import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.utils.Status;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.Getter;

/**
 * Immutable snapshot of an ended span, handed to {@link SpanExporter}.
 * Attributes keep their recording order.
 */
@Getter
public final class SpanData {

    private final String name;

    /** This span's own identity. */
    private final TraceContext context;

    /** The parent's span id, empty for a root. */
    private final String parentSpanId;

    private final Status status;
    private final long startEpochMillis;
    private final long durationNanos;
    private final Map<String, Object> attributes;

    public SpanData(
        String name,
        TraceContext context,
        String parentSpanId,
        Status status,
        long startEpochMillis,
        long durationNanos,
        Map<String, Object> attributes
    ) {
        this.name = name == null ? "" : name;
        this.context = context == null ? TraceContext.INVALID : context;
        this.parentSpanId = parentSpanId == null ? "" : parentSpanId;
        this.status = status;
        this.startEpochMillis = startEpochMillis;
        this.durationNanos = durationNanos;
        this.attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }
}
