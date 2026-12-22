package com.wolfmq.test.integration.store.timer;

import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.TimerStore;
import com.wolfmq.store.domain.timer.TimerBootstrap;
import com.wolfmq.store.domain.timer.service.TimerService;
import com.wolfmq.test.integration.ContextSnapshots;
import com.wolfmq.test.integration.StoreDomainHarness;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * TimerBootstrap.initialize() registers exactly the TimerService and the
 * TimerStoreImpl under the TimerStore SPI key, in the API namespace and again
 * in the default one.
 * (docs/project/design/store-module-wiring-analysis.md §四 TimerBootstrap).
 *
 * <p>initialize() mmaps the timer wheel and the timer checkpoint under the
 * rootDir, and TimerService.initialize() is never driven by any chain (the
 * timer log never loads) - see the §七 observation.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TimerBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeTimerBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(TimerBootstrap.class);
        before = harness.initializeTarget(TimerBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheTimerBeans() {
        assertEquals(
            Set.of(
                TimerService.class.getName(),
                TimerStore.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(TimerStore.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }

    @Test
    void timerStore_ShouldBeTheSameInstanceInBothNamespaces() {
        assertSame(
            harness.context().getBean(TimerStore.class),
            harness.context().getBean(TimerStore.class, ContextNamespace.API)
        );
    }
}
