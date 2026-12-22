package com.wolfmq.store.domain.consumequeue.service;

import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.consumequeue.QueueUnit;
import com.wolfmq.common.domain.consumequeue.ConsumeQueue;
import java.util.List;

/**
 * @renamed from ConsumeQueueGateway to ConsumeQueueFacade
 * @renamed from ConsumeQueueFacade to ConsumeQueueManager
 * @renamed from ConsumeQueueManager to ConsumeQueueProxy
 * @renamed from ConsumeQueueProxy to ConsumeQueueFacade
 */
public class ConsumeQueueFacade {
    private final ConsumeQueueFactory consumeQueueFactory;

    public ConsumeQueueFacade(ConsumeQueueFactory consumeQueueFactory) {
        this.consumeQueueFactory = consumeQueueFactory;
    }

    public void enqueue(CommitEvent event) {
        String topic = event.getMessageBO().getTopic();
        int queueId = event.getMessageBO().getQueueId();

        getQueueStore(topic, queueId).enqueue(event);
    }

    public QueueUnit get(String topic, int queueId, long offset) {
        return getQueueStore(topic, queueId).get(offset);
    }

    public List<QueueUnit> get(String topic, int queueId, long offset, int num) {
        return getQueueStore(topic, queueId).get(offset, num);
    }

    public long assignOffset(String topic, int queueId) {
        return getQueueStore(topic, queueId).assignOffset();
    }

    /** the message reached the commitlog: the queue counter moves to behind its index */
    public void advanceOffset(String topic, int queueId, long queueOffset) {
        getQueueStore(topic, queueId).advanceOffset(queueOffset);
    }

    public long getMinOffset(String topic, int queueId) {
        return getQueueStore(topic, queueId).getMinOffset();
    }

    public long getMaxOffset(String topic, int queueId) {
        return getQueueStore(topic, queueId).getMaxOffset();
    }

    public long rollToOffset(String topic, int queueId, long offset) {
        return getQueueStore(topic, queueId).rollToOffset(offset);
    }

    public boolean existsQueue(String topic, int queueId) {
        return consumeQueueFactory.exists(topic, queueId);
    }

    public void deleteByTopic(String topicName) {

    }

    private ConsumeQueue getQueueStore(String topic, int queueId) {
        return consumeQueueFactory.getOrCreate(topic, queueId);
    }
}
