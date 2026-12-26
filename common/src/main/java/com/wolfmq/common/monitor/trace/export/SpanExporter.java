package com.wolfmq.common.monitor.trace.export;

/**
 * Receives ended spans.
 *
 * <p>Runs on the thread that ends the span, which is the message path: an
 * implementation must be cheap and must not throw.
 */
public interface SpanExporter extends AutoCloseable {

    void export(SpanData span);

    /** Same as {@link AutoCloseable#close()}; declares no checked exception. */
    @Override
    default void close() {
    }
}
