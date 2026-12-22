package com.wolfmq.test.integration.broker.timer;

import com.wolfmq.broker.domain.timer.TimerBootstrap;
import com.wolfmq.test.integration.BrokerDomainHarness;
import com.wolfmq.test.integration.ContextSnapshots;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * broker TimerBootstrap.initialize() registers NOTHING into the context - the
 * only domain bootstrap with zero registrations. the TimerFactory is handed to
 * the TaskLoader, the TimerHook to the ProduceHookManager, both plain object
 * wiring; the timer threads start in start(), which this test never runs.
 * (docs/project/design/broker-module-wiring-analysis.md §四 TimerBootstrap, 0 处).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TimerBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static BrokerDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeTimerBootstrap() {
        harness = BrokerDomainHarness.create(tempDir);
        harness.initializeUpTo(TimerBootstrap.class);
        before = harness.initializeTarget(TimerBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterNothing() {
        assertTrue(before.diff(after).isEmpty(), "the broker TimerBootstrap must not register anything");
    }
}
