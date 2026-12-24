package com.wolfmq.store.domain.dispatcher;

import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import cn.coderule.common.arch.container.ApplicationContext;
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

        CommitHandlerManager handlerManager = findOrCreateHandlerManager();

        dispatchManager = new DispatchManager(
            commitConfig, queueProgress, commitLogManager, handlerManager
        );
        context.register(dispatchManager);

        // create listeners/dispatchers here, otherwise start() iterates empty lists
        dispatchManager.initialize();
    }

    /**
     * the component register owns the handler manager so that it exists before
     * the consume queue / index bootstraps run; standalone usages create it here
     */
    private CommitHandlerManager findOrCreateHandlerManager() {
        CommitHandlerManager handlerManager = null;
        try {
            handlerManager = context.getBean(CommitHandlerManager.class);
        } catch (cn.coderule.common.lang.exception.lang.ClassNotFoundException ignored) {
            // standalone usages don't register the shared handler manager
        }

        if (null == handlerManager) {
            handlerManager = new CommitHandlerManager();
            context.register(handlerManager);
        }

        return handlerManager;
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
