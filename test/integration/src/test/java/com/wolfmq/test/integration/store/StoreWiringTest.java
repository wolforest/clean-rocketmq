package com.wolfmq.test.integration.store;

import cn.coderule.common.arch.container.EventBus;
import cn.coderule.common.lang.exception.lang.ClassNotFoundException;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.consumer.consume.InflightCounter;
import com.wolfmq.common.domain.meta.service.ConsumeOrderService;
import com.wolfmq.common.domain.meta.service.SubscriptionService;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.common.domain.messagequeue.MQService;
import com.wolfmq.common.domain.offset.ConsumerOffsetService;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.foundation.lock.queue.DequeueLock;
import com.wolfmq.common.server.ServerScheduler;
import com.wolfmq.common.server.store.StoreState;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.common.server.store.api.ConsumeOffsetStore;
import com.wolfmq.common.server.store.api.MQStore;
import com.wolfmq.common.server.store.api.TimerStore;
import com.wolfmq.common.server.store.api.meta.SubscriptionStore;
import com.wolfmq.common.server.store.api.meta.TopicStore;
import com.wolfmq.rpc.common.rpc.netty.NettyClient;
import com.wolfmq.store.domain.commitlog.CommitLogFacade;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;
import com.wolfmq.store.domain.dispatcher.CommitHandlerManager;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;
import com.wolfmq.store.domain.index.file.FileIndexService;
import com.wolfmq.store.domain.messagequeue.ack.AckService;
import com.wolfmq.store.domain.messagequeue.ack.InvisibleService;
import com.wolfmq.store.domain.messagequeue.offset.OffsetService;
import com.wolfmq.store.domain.messagequeue.queue.DequeueService;
import com.wolfmq.store.domain.messagequeue.queue.EnqueueService;
import com.wolfmq.store.domain.messagequeue.queue.MessageService;
import com.wolfmq.store.domain.timer.service.TimerService;
import com.wolfmq.store.infra.file.AllocateMappedFileService;
import com.wolfmq.store.infra.memory.TransientPool;
import com.wolfmq.store.server.bootstrap.ComponentRegister;
import com.wolfmq.store.server.bootstrap.StoreRegister;
import com.wolfmq.store.server.ha.server.processor.CommitLogSynchronizer;
import com.wolfmq.test.integration.ContextSnapshots;
import com.wolfmq.test.integration.StoreProcess;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * what a booted store registers, and when
 * (docs/project/design/store-module-wiring-analysis.md §四).
 *
 * <p>the store is booted once per class; the snapshots taken after initialize()
 * and after start() are what the tests assert on.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StoreWiringTest {

    /**
     * what the store exposes to other modules: the *StoreImpl classes under their
     * common SPI type, in the API namespace
     */
    private static final List<Class<?>> API_BEANS = List.of(
        MQStore.class,
        ConsumeOffsetStore.class,
        TimerStore.class,
        CommitLogStore.class,
        TopicStore.class,
        SubscriptionStore.class
    );

    /**
     * what the bootstraps register in the default namespace:
     * config and infrastructure first, then one group per sub domain
     */
    private static final List<Class<?>> DEFAULT_NAMESPACE_BEANS = List.of(
        // wiring: config, state, infrastructure
        StoreConfig.class,
        StoreState.class,
        EventBus.class,
        NettyClient.class,
        ServerScheduler.class,
        AllocateMappedFileService.class,
        StoreRegister.class,
        ComponentRegister.class,
        // offset
        QueueProgress.class,
        ConsumerOffsetService.class,
        // meta
        TopicService.class,
        SubscriptionService.class,
        ConsumeOrderService.class,
        // commitlog, dispatcher, consumequeue, index
        CommitLogFacade.class,
        CommitLogManager.class,
        CommitHandlerManager.class,
        DispatchManager.class,
        ConsumeQueueFacade.class,
        FileIndexService.class,
        // messagequeue
        DequeueLock.class,
        InflightCounter.class,
        EnqueueService.class,
        MessageService.class,
        AckService.class,
        InvisibleService.class,
        OffsetService.class,
        DequeueService.class,
        MQService.class,
        // timer, ha
        TimerService.class,
        CommitLogSynchronizer.class
    );

    @TempDir
    static Path tempDir;

    private StoreProcess store;
    private ContextSnapshots afterInitialize;
    private ContextSnapshots afterStart;

    @BeforeAll
    void bootStore() throws Exception {
        store = StoreProcess.create(tempDir);
        store.initialize();
        afterInitialize = store.snapshot();
        store.start();
        afterStart = store.snapshot();
    }

    @AfterAll
    void shutdownStore() throws Exception {
        store.shutdown();
    }

    @Test
    void apiNamespace_ShouldHoldExactlyTheStoreSpis() {
        Set<String> expected = API_BEANS.stream().map(Class::getName).collect(Collectors.toSet());

        assertEquals(expected, afterInitialize.keys(ContextNamespace.API));
    }

    @Test
    void defaultNamespace_ShouldHoldEveryBeanTheBootstrapsRegister() {
        List<String> missing = afterInitialize.missing(
            ContextNamespace.APP, DEFAULT_NAMESPACE_BEANS.toArray(Class<?>[]::new)
        );

        assertTrue(missing.isEmpty(), () -> "not registered in the default namespace: " + missing);
    }

    @Test
    void transientPool_ShouldBeRegisteredOnlyWhenEnabled() {
        assertEquals(store.storeConfig().isEnableTransientPool(),
            afterInitialize.has(ContextNamespace.APP, TransientPool.class.getName()));
    }

    /**
     * every registration happens during initialize(); start() only starts threads
     * and connections, and injects what was registered later
     * (store-module-wiring-analysis.md §四 "T2 start 期")
     */
    @Test
    void start_ShouldRegisterAndReplaceNothing() {
        List<String> diff = afterInitialize.diff(afterStart);

        assertTrue(diff.isEmpty(), () -> "start() changed the registrations: " + diff);
    }

    @Test
    void storeSpis_ShouldBeReachableFromBothNamespaces() {
        List<Class<?>> registeredInBoth = List.of(
            ConsumeOffsetStore.class, TimerStore.class, TopicStore.class, SubscriptionStore.class
        );

        for (Class<?> spi : registeredInBoth) {
            assertNotNull(store.context().getBean(spi), spi.getName() + " in the default namespace");
            assertNotNull(store.context().getBean(spi, ContextNamespace.API), spi.getName() + " in the API namespace");
        }
    }

    /**
     * known asymmetry: MQStoreImpl and CommitLogStoreImpl are registered in the API
     * namespace only, so a lookup through the default namespace misses them
     * (store-module-wiring-analysis.md §六.1)
     */
    @Test
    void mqStoreAndCommitLogStore_ShouldBeReachableFromTheApiNamespaceOnly() {
        assertNotNull(store.context().getBean(MQStore.class, ContextNamespace.API));
        assertNotNull(store.context().getBean(CommitLogStore.class, ContextNamespace.API));

        assertThrows(ClassNotFoundException.class, () -> store.context().getBean(MQStore.class));
        assertThrows(ClassNotFoundException.class, () -> store.context().getBean(CommitLogStore.class));
    }
}
