package com.wolfmq.test.integration.store.messagequeue;

import cn.coderule.common.lang.exception.lang.ClassNotFoundException;
import com.wolfmq.common.domain.consumer.consume.InflightCounter;
import com.wolfmq.common.domain.messagequeue.MQService;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.foundation.lock.queue.DequeueLock;
import com.wolfmq.common.server.store.api.MQStore;
import com.wolfmq.store.domain.messagequeue.MQBootstrap;
import com.wolfmq.store.domain.messagequeue.ack.AckService;
import com.wolfmq.store.domain.messagequeue.ack.InvisibleService;
import com.wolfmq.store.domain.messagequeue.offset.OffsetService;
import com.wolfmq.store.domain.messagequeue.queue.DequeueService;
import com.wolfmq.store.domain.messagequeue.queue.EnqueueService;
import com.wolfmq.store.domain.messagequeue.queue.MessageService;
import com.wolfmq.test.integration.ContextSnapshots;
import com.wolfmq.test.integration.StoreDomainHarness;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * MQBootstrap.initialize() registers exactly:
 *  - DequeueLock, InflightCounter, EnqueueService, MessageService, AckService,
 *    InvisibleService (the last two via the manually driven AckBootstrap),
 *    OffsetService, DequeueService and MQService - all in the default namespace
 *  - MQStoreImpl under the MQStore SPI key in the API namespace only (the known
 *    MQStore / CommitLogStore asymmetry, store-module-wiring-analysis.md §六.1)
 * (docs/project/design/store-module-wiring-analysis.md §四 MQBootstrap).
 *
 * <p>the CommitLogSynchronizer injection and the dequeue lock thread happen in
 * start(), which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MQBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeMqBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(MQBootstrap.class);
        before = harness.initializeTarget(MQBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheMessageQueueBeans() {
        assertEquals(
            Set.of(
                DequeueLock.class.getName(),
                InflightCounter.class.getName(),
                EnqueueService.class.getName(),
                MessageService.class.getName(),
                AckService.class.getName(),
                InvisibleService.class.getName(),
                OffsetService.class.getName(),
                DequeueService.class.getName(),
                MQService.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(MQStore.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }

    @Test
    void mqStore_ShouldBeReachableFromTheApiNamespaceOnly() {
        assertThrows(ClassNotFoundException.class, () -> harness.context().getBean(MQStore.class));
    }
}
