package com.wolfmq.test.integration.broker.consumer;

import com.wolfmq.broker.api.ConsumerController;
import com.wolfmq.broker.domain.consumer.Consumer;
import com.wolfmq.broker.domain.consumer.ConsumerBootstrap;
import com.wolfmq.broker.domain.consumer.ack.BrokerAckService;
import com.wolfmq.broker.domain.consumer.ack.InvisibleService;
import com.wolfmq.broker.domain.consumer.consumer.ConsumerManager;
import com.wolfmq.broker.domain.consumer.consumer.ConsumeHookManager;
import com.wolfmq.broker.domain.consumer.pop.PopService;
import com.wolfmq.common.domain.consumer.receipt.ReceiptHandler;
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
 * ConsumerBootstrap.initialize() drives the four sub-bootstraps manually and
 * registers exactly:
 *  - ConsumerManager, ConsumeHookManager, ReceiptHandler (the DefaultReceiptHandler
 *    under the ReceiptHandler SPI key, from RenewBootstrap), BrokerAckService and
 *    InvisibleService (from AckBootstrap), PopService (from PopBootstrap) and the
 *    Consumer gateway - all in the default namespace
 *  - the ConsumerController in the API namespace
 * (docs/project/design/broker-module-wiring-analysis.md §四 ConsumerBootstrap).
 *
 * <p>ReviveBootstrap registers nothing (its threads are held in a field), and
 * every thread starts in start(), which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConsumerBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static BrokerDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeConsumerBootstrap() {
        harness = BrokerDomainHarness.create(tempDir);
        harness.initializeUpTo(ConsumerBootstrap.class);
        before = harness.initializeTarget(ConsumerBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheConsumerBeans() {
        assertEquals(
            Set.of(
                ConsumerManager.class.getName(),
                ConsumeHookManager.class.getName(),
                ReceiptHandler.class.getName(),
                BrokerAckService.class.getName(),
                InvisibleService.class.getName(),
                PopService.class.getName(),
                Consumer.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(ConsumerController.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }
}
