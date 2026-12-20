package com.wolfmq.rpc.common.rpc.netty.service.helper;

import cn.coderule.common.concurrent.thread.DefaultThreadFactory;
import cn.coderule.common.util.concurrent.ThreadUtil;
import com.wolfmq.common.config.network.RpcServerConfig;
import com.wolfmq.rpc.common.rpc.netty.handler.RequestCodeCounter;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class NettyMonitor {
    private final RpcServerConfig config;
    private final RequestCodeCounter requestCodeCounter;
    private final ScheduledExecutorService scheduler;

    public NettyMonitor(RpcServerConfig config, RequestCodeCounter requestCodeCounter) {
        this.config = config;
        this.requestCodeCounter = requestCodeCounter;
        this.scheduler = buildScheduler();
    }

    public void start() {
        if (null == requestCodeCounter) {
            return;
        }

        scheduler.scheduleWithFixedDelay(() -> {
            try {
                monitor();
            } catch (Exception e) {
                log.error("Netty monitor error", e);
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    public void shutdown() {
        scheduler.shutdown();
    }

    private void monitor() {
        if (null == requestCodeCounter) {
            return;
        }

        String inBoundSnapshotString = requestCodeCounter.getInBoundSnapshotString();
        if (inBoundSnapshotString != null) {
            log.info("Port: {}, InBound RequestCode: {}", config.getPort(), inBoundSnapshotString);
        }

        String outBoundSnapshotString = requestCodeCounter.getOutBoundSnapshotString();
        if (outBoundSnapshotString != null) {
            log.info("Port: {}, OutBound ResponseCode: {}", config.getPort(), outBoundSnapshotString);
        }
    }

    private ScheduledExecutorService buildScheduler() {
        return ThreadUtil.newScheduledThreadPool(
            1,
            new DefaultThreadFactory("NettyScheduler"),
            new ThreadPoolExecutor.DiscardOldestPolicy());
    }

}
