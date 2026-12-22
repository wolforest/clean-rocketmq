package com.wolfmq.store.domain.consumequeue.rocksdb;

import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.consumequeue.ConsumeQueue;
import com.wolfmq.common.domain.consumequeue.QueueType;
import com.wolfmq.common.domain.consumequeue.QueueUnit;
import java.util.List;

public class RocksdbConsumeQueue implements ConsumeQueue {
    @Override
    public QueueType getQueueType() {
        return QueueType.ERROR;
    }

    @Override
    public String getTopic() {
        return "NO_SUCH_TOPIC";
    }

    @Override
    public int getQueueId() {
        return 0;
    }

    @Override
    public int getUnitSize() {
        return 0;
    }

    @Override
    public void enqueue(CommitEvent event) {

    }

    @Override
    public QueueUnit get(long index) {
        return null;
    }

    @Override
    public List<QueueUnit> get(long index, int num) {
        return List.of();
    }

    @Override
    public long getMinOffset() {
        return 0;
    }

    @Override
    public long getMaxOffset() {
        return 0;
    }

    @Override
    public long rollToOffset(long offset) {
        return 0;
    }

    @Override
    public long assignOffset() {
        return 0;
    }

    @Override
    public void advanceOffset(long offset) {

    }

    @Override
    public void load() {

    }

    @Override
    public void destroy() {

    }
}
