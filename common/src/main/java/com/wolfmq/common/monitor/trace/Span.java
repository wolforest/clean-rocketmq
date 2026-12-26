package com.wolfmq.common.monitor.trace;

/**
 * A single recorded operation.
 *
 * <p>A span's identity is fixed when {@link Tracer#start} creates it: it inherits the
 * parent's trace id, gets a fresh span id and remembers the parent's span id.
 * {@link #context()} returns that identity and can be used directly as the parent of
 * a child span.
 *
 * <p>Fluent methods never return null and the port never throws. A span that is not
 * recording (no-op or not sampled) keeps propagating its context and drops the data.
 * Implementations are not thread-safe, but a span may be created on one thread and
 * ended on another.
 */
public interface Span extends AutoCloseable {

    /** This span's own identity, {@link TraceContext#INVALID} for a no-op span. */
    TraceContext context();

    /** {@code false} means only the context is propagated; skip expensive data collection. */
    boolean isRecording();

    /** Records an attribute; a later value for the same key replaces the earlier one. */
    Span attribute(String key, String value);

    /** Records a numeric attribute (queue id, offset, attempt, timestamp). */
    Span attribute(String key, long value);

    /**
     * Records an exception: its type and message become attributes and the status
     * becomes {@code ERROR}. Records only, the span stays open.
     */
    Span error(Throwable throwable);

    /**
     * Records a business error (a response code, no exception). Records only, the
     * span stays open.
     */
    Span error(String message);

    /**
     * Ends the span and hands it to the exporters. Idempotent. A span with no
     * recorded error ends as {@code OK}.
     */
    void end();

    /** Same as {@link #end()}; declares no checked exception for try-with-resources. */
    @Override
    void close();
}
