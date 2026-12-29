package com.wolfmq.store.server.ha.support;

import java.util.function.BooleanSupplier;

/**
 * polling wait for conditions that depend on HA threads.
 */
public final class Await {

    /**
     * how often the condition is checked
     */
    private static final long POLL_INTERVAL_MS = 20;

    private Await() {
    }

    /**
     * @return true once the condition holds, false if it still doesn't after the timeout
     */
    public static boolean until(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(POLL_INTERVAL_MS);
        }
        return condition.getAsBoolean();
    }
}
