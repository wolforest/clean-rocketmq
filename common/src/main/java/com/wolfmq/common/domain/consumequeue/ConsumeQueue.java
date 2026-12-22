package com.wolfmq.common.domain.consumequeue;

import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import java.util.List;

public interface ConsumeQueue {
    QueueType getQueueType();
    String getTopic();
    int getQueueId();
    int getUnitSize();

    void enqueue(CommitEvent event);
    QueueUnit get(long index);
    List<QueueUnit> get(long index, int num);

    long getMinOffset();
    long getMaxOffset();
    long assignOffset();
    void advanceOffset(long offset);
    long rollToOffset(long offset);

    void load();
    void destroy();
}
