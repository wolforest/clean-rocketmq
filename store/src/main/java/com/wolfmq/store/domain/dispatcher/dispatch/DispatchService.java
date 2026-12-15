package com.wolfmq.store.domain.dispatcher.dispatch;

import cn.coderule.common.lang.concurrent.thread.ServiceThread;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import java.util.List;

public class DispatchService extends ServiceThread {
    private int shardId;

    @Override
    public String getServiceName() {
        return DispatchService.class.getSimpleName() + "-" + shardId;
    }

    public void AddCommitEvent(CommitEvent commitEvent) {

    }

    public void AddCommitEvents(List<CommitEvent> commitEvents) {

    }



    @Override
    public void run() {

    }
}
