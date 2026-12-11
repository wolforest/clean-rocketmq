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
import cn.coderule.common.convention.container.ApplicationContext;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.config.server.StoreConfig;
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

    static void main(String[] args) throws Exception {
        Store store = new Store(args);
        store.addShutdownHook();
        store.initialize();
        store.start();
    }

    private final StoreConfigLoader configLoader;
    @Getter
    private final ApplicationContext context;
    private LifecycleManager componentManager;

    private StoreState storeState;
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

        initStoreState();
        componentManager = new ComponentRegister(context).register();
        componentManager.initialize();
    }

    @Override
    public void start() throws Exception {
        log.info("Store is starting");

        startupLock.lock();
        shutdownLock.lock();

        componentManager.start();
        storeState.setServing(true);

        log.info("Store start successfully");
    }

    public void addShutdownHook() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Store.this.shutdown();
            } catch (Exception e) {
                log.warn("store shutdown hook failed", e);
            }
        }, "StoreShutdownHook"));
    }

    @Override
    public void shutdown() throws Exception {
        log.info("Store is shutting down ...");

        storeState.setServing(false);
        componentManager.shutdown();

        startupLock.unlock();
        shutdownLock.unlock();

        log.info("Store is terminated.");
    }

    @Override
    public void cleanup() throws Exception {
        this.componentManager.cleanup();
    }

    private void initStoreState() {
        boolean isShutdownSuccessful = !shutdownLock.isLocked();

        storeState = new StoreState();
        storeState.setShutdownSuccessfully(isShutdownSuccessful);
        context.register(storeState);
    }

}
