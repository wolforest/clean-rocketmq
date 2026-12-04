package com.wolfmq.store.domain.dispatcher;

import cn.coderule.common.convention.service.Lifecycle;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import cn.coderule.common.convention.container.ApplicationContext;
import com.wolfmq.store.domain.dispatcher.dispatch.DispatchManager;

/**
 * @renamed from CommitLogDispatcherBootstrap to DispatcherBootstrap
 */
public class DispatcherBootstrap implements Lifecycle {
    private final ApplicationContext context;

    private DispatchManager dispatchManager;

    public DispatcherBootstrap(ApplicationContext context) {
        this.context = context;
    }

    @Override
    public void initialize() throws Exception {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        CommitConfig commitConfig = storeConfig.getCommit();
        QueueProgress queueProgress = context.getBean(QueueProgress.class);
        CommitLogManager commitLogManager = context.getBean(CommitLogManager.class);

        CommitHandlerManager handlerManager = new CommitHandlerManager(queueProgress);
        context.register(handlerManager);

        dispatchManager = new DispatchManager(
            commitConfig, queueProgress, commitLogManager, handlerManager
        );
        context.register(dispatchManager);

        // create listeners/dispatchers here, otherwise start() iterates empty lists
        dispatchManager.initialize();
    }

    @Override
    public void start() throws Exception {
        dispatchManager.start();
    }

    @Override
    public void shutdown() throws Exception {
        dispatchManager.shutdown();
    }
}
