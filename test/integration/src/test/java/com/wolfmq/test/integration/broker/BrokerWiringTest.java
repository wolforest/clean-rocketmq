package com.wolfmq.test.integration.broker;

import cn.coderule.common.arch.container.EventBus;
import com.wolfmq.broker.api.ConsumerController;
import com.wolfmq.broker.api.ProducerController;
import com.wolfmq.broker.api.RouteController;
import com.wolfmq.broker.api.TransactionController;
import com.wolfmq.broker.domain.consumer.Consumer;
import com.wolfmq.broker.domain.consumer.ack.BrokerAckService;
import com.wolfmq.broker.domain.consumer.ack.InvisibleService;
import com.wolfmq.broker.domain.consumer.consumer.ConsumeHookManager;
import com.wolfmq.broker.domain.consumer.consumer.ConsumerManager;
import com.wolfmq.broker.domain.consumer.pop.PopService;
import com.wolfmq.broker.domain.route.RouteService;
import com.wolfmq.broker.domain.producer.ProduceHookManager;
import com.wolfmq.broker.domain.producer.ProducerManager;
import com.wolfmq.broker.domain.producer.QueueSelector;
import com.wolfmq.broker.domain.transaction.Transaction;
import com.wolfmq.broker.infra.embed.EmbedConsumeOffsetStore;
import com.wolfmq.broker.infra.embed.EmbedLoadBalance;
import com.wolfmq.broker.infra.embed.EmbedMQStore;
import com.wolfmq.broker.infra.embed.EmbedSubscriptionStore;
import com.wolfmq.broker.infra.embed.EmbedTimerStore;
import com.wolfmq.broker.infra.embed.EmbedTopicStore;
import com.wolfmq.common.config.cli.StoreArgument;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.domain.consumer.receipt.ReceiptHandler;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.common.server.store.api.ConsumeOffsetStore;
import com.wolfmq.common.server.store.api.MQStore;
import com.wolfmq.common.server.store.api.TimerStore;
import com.wolfmq.common.server.store.api.meta.SubscriptionStore;
import com.wolfmq.common.server.store.api.meta.TopicStore;
import com.wolfmq.common.server.task.TaskLoader;
import com.wolfmq.rpc.common.rpc.netty.NettyClient;
import com.wolfmq.rpc.registry.route.RouteLoader;
import com.wolfmq.test.integration.BrokerProcess;
import com.wolfmq.test.integration.ContextSnapshots;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * what a broker with an embedded store registers, and when
 * (docs/project/design/broker-module-wiring-analysis.md §四).
 *
 * <p>the broker is booted once per class; the snapshots taken after initialize()
 * and after start() are what the tests assert on.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BrokerWiringTest {

    private static final String APP = ContextNamespace.APP;
    private static final String API = ContextNamespace.API;

    /**
     * what the server layer (grpc, remoting) is allowed to call: the four
     * controllers, in the API namespace and nowhere else
     */
    private static final List<Class<?>> API_BEANS = List.of(
        RouteController.class,
        ProducerController.class,
        ConsumerController.class,
        TransactionController.class
    );

    /**
     * EmbedStoreBootstrap copies the API namespace of the embedded store into the
     * broker with registerAll(beanMap), which targets the default namespace; the
     * embed stores look the SPIs up there
     */
    private static final List<Class<?>> EMBEDDED_STORE_SPIS = List.of(
        MQStore.class,
        ConsumeOffsetStore.class,
        TimerStore.class,
        CommitLogStore.class,
        TopicStore.class,
        SubscriptionStore.class
    );

    /**
     * the embed / remote facades the domain layer depends on
     */
    private static final List<Class<?>> STORE_FACADES = List.of(
        com.wolfmq.broker.infra.store.MQStore.class,
        com.wolfmq.broker.infra.store.TopicStore.class,
        com.wolfmq.broker.infra.store.SubscriptionStore.class,
        com.wolfmq.broker.infra.store.ConsumeOffsetStore.class,
        com.wolfmq.broker.infra.store.TimerStore.class
    );

    private static final List<Class<?>> EMBED_STORES = List.of(
        EmbedLoadBalance.class,
        EmbedMQStore.class,
        EmbedTopicStore.class,
        EmbedSubscriptionStore.class,
        EmbedConsumeOffsetStore.class,
        EmbedTimerStore.class
    );

    private static final List<Class<?>> DOMAIN_SERVICES = List.of(
        RouteService.class,
        Transaction.class,
        ProducerManager.class,
        ProduceHookManager.class,
        QueueSelector.class,
        ConsumerManager.class,
        ConsumeHookManager.class,
        ReceiptHandler.class,
        BrokerAckService.class,
        InvisibleService.class,
        PopService.class,
        Consumer.class
    );

    @TempDir
    static Path tempDir;

    private BrokerProcess broker;
    private ContextSnapshots afterInitialize;
    private ContextSnapshots afterStart;

    @BeforeAll
    void bootBroker() throws Exception {
        broker = BrokerProcess.create(tempDir);
        broker.initialize();
        afterInitialize = broker.snapshot();
        broker.start();
        afterStart = broker.snapshot();
    }

    @AfterAll
    void shutdownBroker() throws Exception {
        broker.shutdown();
    }

    @Test
    void apiNamespace_ShouldHoldExactlyTheControllers() {
        Set<String> expected = API_BEANS.stream().map(Class::getName).collect(Collectors.toSet());

        assertEquals(expected, afterInitialize.keys(API));
    }

    @Test
    void embeddedStoreSpis_ShouldBeCopiedIntoTheDefaultNamespace() {
        // not into the API namespace: getBean(spi, API) must miss
        List<String> missing = afterInitialize.missing(APP, EMBEDDED_STORE_SPIS.toArray(Class<?>[]::new));
        List<String> inApi = EMBEDDED_STORE_SPIS.stream()
            .map(Class::getName)
            .filter(key -> afterInitialize.has(API, key))
            .toList();

        assertTrue(missing.isEmpty(), () -> "embedded store SPI not in the default namespace: " + missing);
        assertTrue(inApi.isEmpty(), () -> "embedded store SPI registered in the API namespace: " + inApi);
    }

    @Test
    void controllers_ShouldBeReachableFromTheApiNamespace() {
        assertNotNull(broker.context().getBean(RouteController.class, API));
        assertNotNull(broker.context().getBean(ProducerController.class, API));
        assertNotNull(broker.context().getBean(ConsumerController.class, API));
        assertNotNull(broker.context().getBean(TransactionController.class, API));
    }

    @Test
    void defaultNamespace_ShouldHoldConfigInfrastructureAndDomainServices() {
        List<String> missing = afterInitialize.missing(APP,
            BrokerConfig.class, StoreArgument.class, EventBus.class, NettyClient.class, TaskLoader.class);

        assertTrue(missing.isEmpty(), () -> "not registered in the default namespace: " + missing);
        assertAllPresent(STORE_FACADES);
        assertAllPresent(EMBED_STORES);
        assertAllPresent(DOMAIN_SERVICES);
    }

    /**
     * everything is registered during initialize(); start() only starts servers
     * and threads (broker-module-wiring-analysis.md §五)
     */
    @Test
    void start_ShouldRegisterAndReplaceNothing() {
        List<String> diff = afterInitialize.diff(afterStart);

        assertTrue(diff.isEmpty(), () -> "start() changed the registrations: " + diff);
    }

    /**
     * without a registry address the broker does not register itself, so the
     * registration components stay out of the context
     */
    @Test
    void withoutRegistryAddress_ShouldNotRegisterTheRegistryComponents() {
        assertFalse(afterInitialize.has(APP, "com.wolfmq.broker.infra.BrokerRegister"));
        assertFalse(afterInitialize.has(APP, RouteLoader.class.getName()));
    }

    /**
     * known gap (broker-module-wiring-analysis.md §六.1): the ConsumeOrderStore
     * facade and its embed / remote implementations exist, but nothing registers
     * them, while the store side does register its ConsumeOrderService. when the
     * facade gets wired, replace this with a presence assertion.
     */
    @Test
    void knownGap_ConsumeOrderStore_ShouldNotBeRegistered() {
        String facade = com.wolfmq.broker.infra.store.ConsumeOrderStore.class.getName();

        assertFalse(afterInitialize.has(APP, facade));
        assertFalse(afterInitialize.has(API, facade));
    }

    private void assertAllPresent(List<Class<?>> keyClasses) {
        List<String> missing = afterInitialize.missing(APP, keyClasses.toArray(Class<?>[]::new));

        assertTrue(missing.isEmpty(), () -> "not registered in the default namespace: " + missing);
    }
}
