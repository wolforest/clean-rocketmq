package com.wolfmq.common.monitor.telemetry;

import com.wolfmq.common.monitor.Telemetry;
import com.wolfmq.common.monitor.metrics.MetricsRecorder;
import com.wolfmq.common.monitor.metrics.NoopMetricsRecorder;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.noop.NoopTracer;

public class NoopTelemetry implements Telemetry {
    public static final Telemetry INSTANCE = new NoopTelemetry();

    private boolean enabled = true;

    @Override
    public void enable() {
        enabled = true;
    }

    @Override
    public void disable() {
        enabled = false;
    }

    @Override
    public boolean isEnabled() {
        return this.enabled;
    }

    @Override
    public MetricsRecorder metrics() {
        return NoopMetricsRecorder.INSTANCE;
    }

    @Override
    public Tracer tracer() {
        return NoopTracer.INSTANCE;
    }
}
