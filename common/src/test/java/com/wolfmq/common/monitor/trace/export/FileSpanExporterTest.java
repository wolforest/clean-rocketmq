package com.wolfmq.common.monitor.trace.export;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.TraceContext;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.utils.Status;
import com.wolfmq.common.monitor.trace.wolf.WolfTracer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileSpanExporterTest {

    @TempDir
    Path dir;

    @Test
    void export_writesOneLinePerSpanWithTheThreeIds() throws IOException {
        Path file = dir.resolve("trace.log");
        FileSpanExporter exporter = new FileSpanExporter(file);
        Tracer tracer = new WolfTracer(exporter);

        Span parent = tracer.start("parent");
        try (Span child = tracer.start("child", parent.context())) {
            child.attribute("topic", "order-created").attribute("queueOffset", 7);
            child.error("ILLEGAL_MESSAGE_ID");
        }
        parent.end();
        exporter.close();

        List<String> lines = Files.readAllLines(file);
        assertEquals(2, lines.size());

        String line = lines.get(0);
        assertTrue(line.contains(" ERROR child "), line);
        assertTrue(line.contains(" trace=" + parent.context().getTraceId()), line);
        assertTrue(line.contains(" parent=" + parent.context().getSpanId()), line);
        assertTrue(line.contains("topic=order-created, queueOffset=7"), line);
        assertTrue(lines.get(1).contains(" parent=-"), lines.get(1));
    }

    @Test
    void export_afterClose_isHarmless() {
        FileSpanExporter exporter = new FileSpanExporter(dir.resolve("closed.log"));
        exporter.close();
        exporter.close();
        exporter.export(new SpanData("x", TraceContext.INVALID, "", Status.OK, 0, 0, Map.of()));
        assertEquals(0, exporter.getDropped());
    }

    @Test
    void constructor_unopenablePath_failsFast() throws IOException {
        Path plainFile = Files.createFile(dir.resolve("plain"));
        assertThrows(UncheckedIOException.class,
            () -> new FileSpanExporter(plainFile.resolve("trace.log")));
    }

    @Test
    void export_concurrentThreads_writeWholeLines() throws Exception {
        Path file = dir.resolve("concurrent.log");
        FileSpanExporter exporter = new FileSpanExporter(file);
        Tracer tracer = new WolfTracer(exporter);

        int threads = 2;
        int perThread = 2_000;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(executor.submit(() -> {
                    for (int i = 0; i < perThread; i++) {
                        tracer.start("concurrent").end();
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        exporter.close();

        List<String> lines = Files.readAllLines(file);
        assertEquals((long) threads * perThread, lines.size());
        assertTrue(lines.stream().allMatch(line -> line.endsWith("}")));
        assertEquals(0, exporter.getDropped());
    }
}
