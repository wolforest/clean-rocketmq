package com.wolfmq.common.monitor.trace.export;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Keeps every exported span in memory, for tests and demos. */
public final class InMemorySpanExporter implements SpanExporter {

    private final List<SpanData> spans = new CopyOnWriteArrayList<>();

    @Override
    public void export(SpanData span) {
        if (span != null) {
            spans.add(span);
        }
    }

    /** The exported spans, in the order they were ended. */
    public List<SpanData> getSpans() {
        return List.copyOf(spans);
    }

    public void clear() {
        spans.clear();
    }
}
