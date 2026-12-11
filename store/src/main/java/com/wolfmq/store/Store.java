package com.wolfmq.store;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.convention.service.LifecycleManager;
import com.wolfmq.common.config.cli.StoreArgument;
import com.wolfmq.common.config.cli.StoreConfigLoader;
import com.wolfmq.common.foundation.lock.server.StartupLock;
import com.wolfmq.common.foundation.lock.server.ShutdownLock;
import com.wolfmq.common.server.store.StoreState;
import com.wolfmq.store.server.bootstrap.ContextInitializer;
import com.wolfmq.store.server.bootstrap.ComponentRegister;
import com.wolfmq.store.server.bootstrap.StoreCheckpoint;
import cn.coderule.common.convention.container.ApplicationContext;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.checkpoint.bakeup.CheckPoint;
import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

/**
 * gateway of store module
 *  - main()
 *  - input:
 *   * StoreConfig
 *   * monitor bootstrap
 *  - output:
 *   * self
 *   * API bootstrap
 */
@Slf4j
public class Store implements Lifecycle {

    public static void main(String[] args) throws Exception {
        Store store = new Store(args);
        store.initialize();
        store.start();
    }

    private final StoreConfigLoader configLoader;
    @Getter
    private final ApplicationContext context;
    private LifecycleManager componentManager;

    private StoreState storeState;
    private StoreCheckpoint checkpoint;
    private StartupLock startupLock;
    private ShutdownLock shutdownLock;

    public Store(String[] args) {
        this.configLoader = new StoreConfigLoader(args);
        this.context = new ApplicationContext(ContextNamespace.APP);
    }

    public Store(@NonNull StoreArgument argument) {
        this.configLoader = new StoreConfigLoader(argument);
        this.context = new ApplicationContext(ContextNamespace.APP);
    }

    @Override
    public void initialize() throws Exception {
        ContextInitializer.init(configLoader, context);

        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        startupLock = new StartupLock(storeConfig.getPath().getLockFile());
        shutdownLock = new ShutdownLock(storeConfig.getPath().getAbortFile());

        initCheckPoint(storeConfig);
        componentManager = new ComponentRegister(context).register();
        componentManager.initialize();
    }

    @Override
    public void start() throws Exception {
        log.info("Store is starting");

        startupLock.lock();
        componentManager.start();
        storeState.setServing(true);

        log.info("Store start successfully");
    }

    @Override
    public void shutdown() throws Exception {
        log.info("Store is shutting down ...");

        storeState.setServing(false);
        shutdownLock.lock();
        componentManager.shutdown();
        checkpoint.save();

        startupLock.unlock();
        shutdownLock.unlock();

        log.info("Store is terminated.");
    }

    @Override
    public void cleanup() throws Exception {
        this.componentManager.cleanup();
    }

    private void initCheckPoint(StoreConfig storeConfig) {
        boolean isShutdownSuccessful = !shutdownLock.isLocked();

        storeState = new StoreState();
        storeState.setShutdownSuccessfully(isShutdownSuccessful);

        checkpoint = new StoreCheckpoint(storeConfig.getPath().getCheckpointPath());
        checkpoint.setShutdownSuccessful(isShutdownSuccessful);

        checkpoint.load();
        context.register(checkpoint, CheckPoint.class);
    }

}
