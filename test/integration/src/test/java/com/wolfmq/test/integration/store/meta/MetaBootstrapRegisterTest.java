package com.wolfmq.test.integration.store.meta;

import com.wolfmq.common.domain.meta.service.ConsumeOrderService;
import com.wolfmq.common.domain.meta.service.SubscriptionService;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.meta.SubscriptionStore;
import com.wolfmq.common.server.store.api.meta.TopicStore;
import com.wolfmq.store.domain.meta.MetaBootstrap;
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
 * MetaBootstrap.initialize() registers exactly:
 *  - TopicService / SubscriptionService / ConsumeOrderService (the Default*
 *    implementations)
 *  - TopicStoreImpl and SubscriptionStoreImpl under their SPI keys, in the API
 *    namespace and again in the default one
 * (docs/project/design/store-module-wiring-analysis.md §四 MetaBootstrap).
 *
 * <p>the ConsumeQueueFacade and StoreRegister injections happen in start(),
 * which this test never runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MetaBootstrapRegisterTest {

    @TempDir
    static Path tempDir;

    private static StoreDomainHarness harness;
    private static ContextSnapshots before;
    private static ContextSnapshots after;

    @BeforeAll
    void initializeMetaBootstrap() {
        harness = StoreDomainHarness.create(tempDir);
        harness.initializeUpTo(MetaBootstrap.class);
        before = harness.initializeTarget(MetaBootstrap.class);
        after = harness.snapshot();
    }

    @Test
    void initialize_ShouldRegisterExactlyTheMetaBeans() {
        assertEquals(
            Set.of(
                TopicService.class.getName(),
                SubscriptionService.class.getName(),
                ConsumeOrderService.class.getName(),
                TopicStore.class.getName(),
                SubscriptionStore.class.getName()
            ),
            after.addedKeys(ContextNamespace.APP, before)
        );
        assertEquals(
            Set.of(TopicStore.class.getName(), SubscriptionStore.class.getName()),
            after.addedKeys(ContextNamespace.API, before)
        );
    }

    @Test
    void metaStores_ShouldBeTheSameInstancesInBothNamespaces() {
        assertSame(
            harness.context().getBean(TopicStore.class),
            harness.context().getBean(TopicStore.class, ContextNamespace.API)
        );
        assertSame(
            harness.context().getBean(SubscriptionStore.class),
            harness.context().getBean(SubscriptionStore.class, ContextNamespace.API)
        );
    }
}
