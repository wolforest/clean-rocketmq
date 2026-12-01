package com.wolfmq.store.server.ha.core;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.lang.concurrent.thread.DefaultThreadFactory;
import cn.coderule.common.util.lang.ThreadUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.store.server.bootstrap.StoreRegister;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;

/**
 * cluster service:
 * - communicate with registry
 *   - register master
 *   - register slave if no master registered
 *   - registry heartbeat
 * - initialize M/S
 *   - send ha info
 *   - handshake
 *   - syn metadata
 */
@Slf4j
public class ClusterService implements Lifecycle {
    private final StoreConfig storeConfig;
    private final StoreRegister storeRegister;

    private final ScheduledExecutorService registerScheduler;
    private final ScheduledExecutorService heartbeatScheduler;

    private boolean shouldRegister = true;

    public ClusterService(StoreConfig storeConfig, StoreRegister storeRegister) {
        this.storeConfig = storeConfig;
        this.storeRegister = storeRegister;

        heartbeatScheduler = ThreadUtil.newScheduledThreadPool(
            1,
            new DefaultThreadFactory("StoreHeartbeatThread_")
        );

        registerScheduler = ThreadUtil.newScheduledThreadPool(
            1,
            new DefaultThreadFactory("StoreRegisterThread_")
        );
    }

    @Override
    public void start() throws Exception {
        shouldRegister = storeConfig.isMaster();
        startRegister();
        startHeartbeat();
    }

    @Override
    public void shutdown() throws Exception {
        heartbeatScheduler.shutdown();
        registerScheduler.shutdown();
        unregisterStore();
    }

    private void registerStore() {
        if (!shouldRegister) {
            return;
        }

        try {
            storeRegister.registerStore(true, false, true);
        } catch (Exception e) {
            log.error("Failed to register store", e);
        }
    }

    private void unregisterStore() {
        if (!shouldRegister) {
            return;
        }

        storeRegister.unregisterStore();
    }

    private void startHeartbeat() {
        if (!shouldRegister) {
            return;
        }

        heartbeatScheduler.scheduleAtFixedRate(
            storeRegister::heartbeat,
            1000,
            storeConfig.getRegistryHeartbeatInterval(),
            TimeUnit.MILLISECONDS
        );
    }

    /**
     * register store at a fixed interval
     * this is the original way of opensource rocketmq
     * It's better to use heart beat instead
     */
    private void startRegister() {
        if (!shouldRegister) {
            return;
        }

        int interval = Math.min(storeConfig.getRegisterInterval(), 60_000);
        interval = Math.max(interval, 10_000);

        registerScheduler.scheduleAtFixedRate(
            ClusterService.this::registerStore,
            0,
            interval,
            TimeUnit.MILLISECONDS
        );
    }


}
