package com.wolfmq.common.monitor.telemetry;

import com.wolfmq.common.monitor.Telemetry;

public class TelemetryFactory {
    private static Telemetry INSTANCE = null;

    public static Telemetry getTelemetry() {
        if (INSTANCE != null) {
            return INSTANCE;
        }

        return NoopTelemetry.INSTANCE;
    }

    public static void setTelemetry(Telemetry telemetry) {
        INSTANCE = telemetry;
    }
}
