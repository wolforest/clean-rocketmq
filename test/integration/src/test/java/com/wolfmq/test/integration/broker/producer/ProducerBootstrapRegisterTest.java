package com.wolfmq.test.integration.broker.producer;

import com.wolfmq.broker.api.ProducerController;
import com.wolfmq.broker.domain.producer.ProducerBootstrap;
import com.wolfmq.broker.domain.producer.ProducerManager;
import com.wolfmq.broker.domain.producer.ProduceHookManager;
import com.wolfmq.broker.domain.producer.QueueSelector;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.test.integration.BrokerDomainHarness;
import com.wolfmq.test.integration.ContextSnapshots;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ProducerBootstrap.initialize() registers exactly the ProduceHookManager, the
 * QueueSelector and the ProducerManager in the default namespace, and the
 * ProducerController in the API namespace.
 * (docs/project/design/broker-module-wiring-analysis.md §四 ProducerBootstrap).
 *
 * <p>the EnqueueService it builds is held by the bootstrap only (never
 * registered) and its thread pool starts no threads until start(), which this
 * test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProducerBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static BrokerDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeProducerBootstrap() {
        harness = BrokerDomainHarness.create(tempDir);
        harness.initializeUpTo(ProducerBootstrap.class);
        before = harness.initializeTarget(ProducerBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheProducerBeans() {
        assertEquals(
            Set.of(
                ProduceHookManager.class.getName(),
                QueueSelector.class.getName(),
                ProducerManager.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(ProducerController.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }
}
