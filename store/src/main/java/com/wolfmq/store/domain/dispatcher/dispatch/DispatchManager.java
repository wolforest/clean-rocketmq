package com.wolfmq.store.domain.dispatcher.dispatch;

import cn.coderule.common.convention.service.Lifecycle;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.commitlog.file.CommitLogManager;
import com.wolfmq.store.domain.dispatcher.CommitHandlerManager;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;

/**
 * Manage a group of per-shard CommitDispatchers.
 *
 * dispatch is single-threaded per shard: one CommitDispatcher per commitLog shard
 * reads events in commitlog order and dispatches them synchronously, which keeps
 * the per-shard event order and the monotonic queue-commitOffset watermark consistent.
 *
 * @renamed from DispatcherManager to DispatchManager
 */
public class DispatchManager implements Lifecycle {
    private final CommitConfig config;

    private final QueueProgress queueProgress;
    private final CommitLogManager manager;
    private final CommitHandlerManager handlerManager;

    @Getter
    private final List<CommitDispatcher> dispatcherList = new ArrayList<>();

    public DispatchManager(
        CommitConfig config,
        QueueProgress queueProgress,
        CommitLogManager manager,
        CommitHandlerManager handlerManager
    ) {
        this.config = config;
        this.queueProgress = queueProgress;
        this.manager = manager;
        this.handlerManager = handlerManager;
    }

    @Override
    public void initialize() throws Exception {
        createDispatchers();
    }

    @Override
    public void start() throws Exception {
        for (CommitDispatcher dispatcher : dispatcherList) {
            dispatcher.start();
        }
    }

    @Override
    public void shutdown() throws Exception {
        for (CommitDispatcher dispatcher : dispatcherList) {
            dispatcher.shutdown();
        }
    }

    private void createDispatchers() {
        for (int i = 0; i < config.getShardingNumber(); i++) {
            CommitLog commitLog = manager.selectByShard(i);
            CommitDispatcher dispatcher = new CommitDispatcher(handlerManager, commitLog, queueProgress, config);
            dispatcherList.add(dispatcher);
        }
    }

}
