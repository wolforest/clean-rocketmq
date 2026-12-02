package com.wolfmq.common.monitor.metrics;

import com.wolfmq.common.monitor.telemetry.Labels;
import java.util.function.LongSupplier;

/**
 * Records metrics by convention.
 * The metric setting (type, unit) is resolved from the metric catalog by {@code metricName},
 * and must be registered at bootstrap. An unknown metric name is dropped with a one-time
 * warning; telemetry never breaks the message path.
 *
 * <ul>
 *   <li>{@code add}: change a series by a delta; the direction (COUNTER / UP_DOWN_COUNTER)
 *       comes from the catalog</li>
 *   <li>{@code set}: push an instantaneous value (synchronous gauge)</li>
 *   <li>{@code record}: record a distribution (histogram, in milliseconds)</li>
 *   <li>{@code gauge}: register a value source, read by the collector (observable gauge)</li>
 * </ul>
 */
public interface MetricsRecorder {

    /**
     * Changes a series by a delta.
     *
     * <p>The direction is decided by the metric catalog:
     * <ul>
     *   <li>{@code COUNTER}: only increases; a negative {@code value} is dropped
     *       with a warning</li>
     *   <li>{@code UP_DOWN_COUNTER}: increases and decreases
     *       (in-flight messages, active channels)</li>
     * </ul>
     *
     * @param metricName metric name registered in the catalog
     * @param value      delta to apply
     */
    void add(String metricName, long value);

    /**
     * Changes a series by a delta, see {@link #add(String, long)}.
     *
     * @param labels series dimensions; the label keys of a metric name should stay stable
     */
    void add(String metricName, long value, Labels labels);

    /**
     * Pushes an instantaneous value (synchronous gauge).
     *
     * <p>For low-frequency local state: push at the change site (channel count,
     * queue length). For values that change on the hot path or already live in a
     * getter, prefer {@link #gauge(String, LongSupplier, Labels)}.
     *
     * @param metricName metric name registered in the catalog
     * @param value      current value of the series
     */
    void set(String metricName, long value);

    /**
     * Pushes an instantaneous value, see {@link #set(String, long)}.
     *
     * @param labels series dimensions; the label keys of a metric name should stay stable
     */
    void set(String metricName, long value, Labels labels);

    /**
     * Records a value into a distribution (histogram).
     *
     * <p>The unit is milliseconds, aligned with the default bucket boundaries
     * {@code [0, 5, 10, 25, 50, ..., 10000]}.
     *
     * @param metricName metric name registered in the catalog
     * @param value      observed duration in milliseconds
     */
    void record(String metricName, long value);

    /**
     * Records a value into a distribution, see {@link #record(String, long)}.
     *
     * @param labels series dimensions; the label keys of a metric name should stay stable
     */
    void record(String metricName, long value, Labels labels);

    /**
     * Registers a value source for an observable gauge.
     *
     * <p>This is a registration, not a recording: the supplier is read by the
     * collector at every collection interval (60s by default), so the hot path
     * pays nothing. Prefer it for state that changes frequently or already lives
     * in a getter (offsets, in-flight counters, thread pool queue sizes).
     *
     * <p>The supplier runs on the collector thread: keep it cheap and non-blocking
     * (read a field or an atomic, no I/O). A thrown exception only drops this
     * series for one collection. Registering the same {@code metricName} again
     * replaces the supplier.
     *
     * @param metricName metric name registered in the catalog
     * @param supplier   reads the current value at collection time
     */
    void gauge(String metricName, LongSupplier supplier);

    /**
     * Registers a value source for an observable gauge, see
     * {@link #gauge(String, LongSupplier)}.
     *
     * @param labels series dimensions; each label set forms its own series
     */
    void gauge(String metricName, LongSupplier supplier, Labels labels);

    /**
     * Adds 1 to the series, see {@link #add(String, long)}.
     *
     * @param metricName metric name registered in the catalog
     */
    default void add(String metricName) {
        add(metricName, 1L);
    }

    /**
     * Adds 1 to the series, see {@link #add(String, long, Labels)}.
     *
     * @param labels series dimensions; the label keys of a metric name should stay stable
     */
    default void add(String metricName, Labels labels) {
        add(metricName, 1L, labels);
    }
}
