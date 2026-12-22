package com.wolfmq.test.integration.store.consumequeue;

import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.store.domain.consumequeue.ConsumeQueueBootstrap;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;
import com.wolfmq.test.integration.ContextSnapshots;
import com.wolfmq.test.integration.StoreDomainHarness;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ConsumeQueueBootstrap.initialize() registers exactly the ConsumeQueueFacade
 * in the default namespace.
 * (docs/project/design/store-module-wiring-analysis.md §四 ConsumeQueueBootstrap).
 *
 * <p>the flusher/loader/recovery hooks and the ConsumeQueueCommitHandler are
 * wired between objects, not through the context; queue files are created
 * lazily on first access (ConsumeQueueFactory.createAll() is empty), and the
 * flusher thread starts in start(), which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConsumeQueueBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeConsumeQueueBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(ConsumeQueueBootstrap.class);
        before = harness.initializeTarget(ConsumeQueueBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheConsumeQueueBeans() {
        assertEquals(
            Set.of(ConsumeQueueFacade.class.getName()),
            after.addedKeys(ContextNamespace.APP, before)
        );
    }
}
