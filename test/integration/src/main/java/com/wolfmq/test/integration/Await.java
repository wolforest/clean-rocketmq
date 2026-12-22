package com.wolfmq.test.integration;

import java.util.function.Supplier;

/**
 * polls a condition with a timeout, for the asynchronous parts of a running
 * store / broker (dispatch threads, port binding, background saves).
 */
public final class Await {

    private static final long TIMEOUT_MILLIS = 15_000;
    private static final long STEP_MILLIS = 50;

    private Await() {
    }

    /**
     * waits until the condition holds, then returns; fails with the given
     * description and the elapsed time when the timeout is reached
     */
    public static void until(String what, Supplier<Boolean> condition) {
        long start = System.currentTimeMillis();
        while (!condition.get()) {
            long elapsed = System.currentTimeMillis() - start;
            if (elapsed > TIMEOUT_MILLIS) {
                throw new AssertionError(what + " not reached within " + TIMEOUT_MILLIS + " ms"
                    + " (last waited " + elapsed + " ms)");
            }
            try {
                Thread.sleep(STEP_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting for " + what, e);
            }
        }
    }
}
