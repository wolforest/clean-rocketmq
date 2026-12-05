package com.wolfmq.common.monitor;

import com.wolfmq.common.monitor.metrics.MetricsRecorder;
import com.wolfmq.common.monitor.telemetry.TelemetryFactory;
import com.wolfmq.common.monitor.trace.Tracer;

public interface Telemetry {
    static Telemetry getInstance() {
        return TelemetryFactory.getTelemetry();
    }

    void enable();
    void disable();
    boolean isEnabled();

    MetricsRecorder metrics();
    Tracer tracer();
}
