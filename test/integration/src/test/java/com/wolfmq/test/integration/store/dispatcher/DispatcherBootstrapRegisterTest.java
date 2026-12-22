package com.wolfmq.test.integration.store.dispatcher;

import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.store.domain.dispatcher.CommitHandlerManager;
import com.wolfmq.store.domain.dispatcher.DispatcherBootstrap;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;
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
 * DispatcherBootstrap.initialize() registers exactly CommitHandlerManager and
 * DispatchManager in the default namespace.
 * (docs/project/design/store-module-wiring-analysis.md §四 DispatcherBootstrap).
 *
 * <p>initialize() builds one CommitListener per shard but the dispatch threads
 * start in start(), which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DispatcherBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeDispatcherBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(DispatcherBootstrap.class);
        before = harness.initializeTarget(DispatcherBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheDispatcherBeans() {
        assertEquals(
            Set.of(
                CommitHandlerManager.class.getName(),
                DispatchManager.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
    }
}
