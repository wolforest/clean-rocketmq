package com.wolfmq.common.monitor.trace.export;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Writes one span per line, readable and greppable.
 *
 * <p>Demo grade: synchronous, one flush per span, no rolling. An I/O failure drops
 * the span and counts it; it never reaches the caller.
 */
public final class FileSpanExporter implements SpanExporter {
    private static final DateTimeFormatter TIME =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final FileAppender appender;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicLong dropped = new AtomicLong();

    /** Fails fast: a trace file that cannot be opened is a wiring problem. */
    public FileSpanExporter(Path path) {
        try {
            this.appender = new FileAppender(path);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open trace file: " + path, e);
        }
    }

    @Override
    public void export(SpanData span) {
        if (span == null || closed.get()) {
            return;
        }
        try {
            appender.appendLine(format(span));
        } catch (IOException | IllegalStateException e) {
            dropped.incrementAndGet();
        }
    }

    /** Spans lost to an I/O failure or to an export after close. */
    public long getDropped() {
        return dropped.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                appender.close();
            } catch (IOException ignored) {
                // nothing left to write
            }
        }
    }

    static String format(SpanData span) {
        StringBuilder line = new StringBuilder(160);
        line.append(TIME.format(Instant.ofEpochMilli(span.getStartEpochMillis())))
            .append(' ').append(formatDuration(span.getDurationNanos()))
            .append(' ').append(span.getStatus())
            .append(' ').append(span.getName())
            .append(" trace=").append(span.getContext().getTraceId())
            .append(" span=").append(span.getContext().getSpanId())
            .append(" parent=").append(span.getParentSpanId().isEmpty() ? "-" : span.getParentSpanId())
            .append(" {");

        boolean first = true;
        for (Map.Entry<String, Object> attribute : span.getAttributes().entrySet()) {
            if (!first) {
                line.append(", ");
            }
            line.append(attribute.getKey()).append('=').append(attribute.getValue());
            first = false;
        }
        return line.append('}').toString();
    }

    private static String formatDuration(long durationNanos) {
        long micros = durationNanos / 1_000L;
        long millis = micros / 1_000L;
        long fraction = micros % 1_000L;
        return millis + "." + (fraction < 100 ? "0" : "") + (fraction < 10 ? "0" : "") + fraction + "ms";
    }
}
