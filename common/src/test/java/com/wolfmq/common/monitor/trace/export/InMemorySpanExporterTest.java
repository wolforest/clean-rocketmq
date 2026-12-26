package com.wolfmq.common.monitor.trace.export;

import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.utils.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemorySpanExporterTest {

    @Test
    void export_keepsTheEndOrder() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        exporter.export(data("first"));
        exporter.export(data("second"));

        List<SpanData> spans = exporter.getSpans();
        assertEquals(2, spans.size());
        assertEquals("first", spans.get(0).getName());
        assertEquals("second", spans.get(1).getName());
    }

    @Test
    void getSpans_isUnmodifiable() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        exporter.export(data("x"));
        assertThrows(UnsupportedOperationException.class, () -> exporter.getSpans().add(data("y")));
    }

    @Test
    void export_null_isIgnored() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        exporter.export(null);
        assertTrue(exporter.getSpans().isEmpty());
    }

    @Test
    void clear_removesEverything() {
        InMemorySpanExporter exporter = new InMemorySpanExporter();
        exporter.export(data("x"));
        exporter.clear();
        assertTrue(exporter.getSpans().isEmpty());
    }

    private static SpanData data(String name) {
        return new SpanData(name, TraceContext.INVALID, "", Status.OK, 0, 0, Map.of());
    }
}
