package com.wolfmq.store.domain.consumequeue;

import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFactory;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;
import com.wolfmq.store.domain.consumequeue.file.ConsumeQueueFlusher;
import com.wolfmq.store.domain.consumequeue.file.ConsumeQueueLoader;
import com.wolfmq.store.domain.consumequeue.file.ConsumeQueueRecovery;
import com.wolfmq.store.domain.dispatcher.CommitHandlerManager;
import cn.coderule.common.arch.container.ApplicationContext;
import com.wolfmq.common.domain.offset.QueueProgress;

public class ConsumeQueueBootstrap implements Lifecycle {
    private final ApplicationContext context;

    private ConsumeQueueConfig consumeQueueConfig;

    private ConsumeQueueFlusher flusher;
    private ConsumeQueueLoader loader;
    private ConsumeQueueRecovery recovery;
    private ConsumeQueueFacade consumeQueueFacade;

    public ConsumeQueueBootstrap(ApplicationContext context) {
        this.context = context;
    }

    @Override
    public void initialize() throws Exception {
        initConfig();
        initConsumeQueue();

        loader.load();
        recovery.recover();
        recoverDispatchedOffset();

        registerDispatchHandler();
    }

    @Override
    public void start() throws Exception {
        flusher.start();
    }

    @Override
    public void shutdown() throws Exception {
        flusher.shutdown();
    }

    private void recoverDispatchedOffset() {
        QueueProgress queueProgress = context.getBean(QueueProgress.class);
        if (!queueProgress.isShutdownSuccessfully()) {
            queueProgress.recoverDispatchedOffset();
        }
    }

    private void initConfig() {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        consumeQueueConfig = storeConfig.getConsumeQueue();
    }

    private void initConsumeQueue() {
        QueueProgress queueProgress = context.getBean(QueueProgress.class);
        flusher = new ConsumeQueueFlusher(consumeQueueConfig, queueProgress);
        loader = new ConsumeQueueLoader(consumeQueueConfig);

        recovery = new ConsumeQueueRecovery(consumeQueueConfig, queueProgress);

        ConsumeQueueFactory consumeQueueFactory = initConsumeQueueFactory();
        consumeQueueFacade = new ConsumeQueueFacade(consumeQueueFactory);
        context.register(consumeQueueFacade);
    }

    private ConsumeQueueFactory initConsumeQueueFactory() {
        ConsumeQueueFactory consumeQueueFactory = new ConsumeQueueFactory(
            context.getBean(StoreConfig.class),
            consumeQueueConfig,
            context.getBean(TopicService.class),
            context.getBean(QueueProgress.class)
        );

        consumeQueueFactory.addCreateHook(flusher);
        consumeQueueFactory.addCreateHook(loader);
        consumeQueueFactory.addCreateHook(recovery);

        consumeQueueFactory.createAll();
        return consumeQueueFactory;
    }

    private void registerDispatchHandler() {
        CommitHandlerManager handlerManager = context.getBean(CommitHandlerManager.class);
        ConsumeQueueCommitHandler handler = new ConsumeQueueCommitHandler(consumeQueueFacade);
        handlerManager.register(handler);
    }
}
