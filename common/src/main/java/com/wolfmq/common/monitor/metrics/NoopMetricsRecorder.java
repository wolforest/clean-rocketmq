package com.wolfmq.common.monitor.metrics;

import com.wolfmq.common.monitor.telemetry.Labels;
import java.util.function.LongSupplier;

public class NoopMetricsRecorder implements MetricsRecorder {
    public static final NoopMetricsRecorder INSTANCE = new NoopMetricsRecorder();

    @Override
    public void add(String metricName, long value) {

    }

    @Override
    public void add(String metricName, long value, Labels labels) {

    }

    @Override
    public void set(String metricName, long value) {

    }

    @Override
    public void set(String metricName, long value, Labels labels) {

    }

    @Override
    public void record(String metricName, long value) {

    }

    @Override
    public void record(String metricName, long value, Labels labels) {

    }

    @Override
    public void gauge(String metricName, LongSupplier supplier) {

    }

    @Override
    public void gauge(String metricName, LongSupplier supplier, Labels labels) {

    }
}
