package com.wolfmq.test.integration.store.offset;

import com.wolfmq.common.domain.offset.ConsumerOffsetService;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.ConsumeOffsetStore;
import com.wolfmq.store.domain.offset.OffsetBootstrap;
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
 * OffsetBootstrap.initialize() registers exactly:
 *  - ConsumerOffsetService (the DefaultConsumerOffsetService)
 *  - ConsumeOffsetStoreImpl under the ConsumeOffsetStore SPI key, in the API
 *    namespace and again in the default one
 *  - QueueProgress (the DefaultQueueProgress; the IndexOffsetManager it wraps
 *    is deliberately not registered - it is reachable only through QueueProgress)
 * (docs/project/design/store-module-wiring-analysis.md §四 OffsetBootstrap)
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OffsetBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeOffsetBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(OffsetBootstrap.class);
        before = harness.initializeTarget(OffsetBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheOffsetBeans() {
        assertEquals(
            Set.of(
                ConsumerOffsetService.class.getName(),
                ConsumeOffsetStore.class.getName(),
                QueueProgress.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(ConsumeOffsetStore.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }

    @Test
    void consumeOffsetStore_ShouldBeTheSameInstanceInBothNamespaces() {
        assertSame(
            harness.context().getBean(ConsumeOffsetStore.class),
            harness.context().getBean(ConsumeOffsetStore.class, ContextNamespace.API)
        );
    }
}
