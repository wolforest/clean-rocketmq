package com.wolfmq.store.domain.consumequeue;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.commitlog.dispatch.CommitHandler;
import com.wolfmq.common.foundation.lock.queue.EnqueueLock;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;

/**
 * @renamed from QueueCommitEventHandler to ConsumeQueueCommitHandler
 */
public class ConsumeQueueCommitHandler implements CommitHandler {
    private final ConsumeQueueFacade consumeQueueFacade;
    private final EnqueueLock enqueueLock;

    public ConsumeQueueCommitHandler(ConsumeQueueFacade consumeQueueFacade) {
        this.consumeQueueFacade = consumeQueueFacade;
        enqueueLock = new EnqueueLock();
    }

    @Override
    public void handle(CommitEvent event) {
        MessageBO messageBO = event.getMessageBO();
        // skip prepare and rollback message
        // store normal and commit message
        if (!messageBO.isNormalOrCommitMessage()) {
            return;
        }

        String topic = messageBO.getTopic();
        int queueId = messageBO.getQueueId();

        try {
            enqueueLock.lock(topic, queueId);

            consumeQueueFacade.enqueue(event);
        } finally {
            enqueueLock.unlock(topic, queueId);
        }
    }
}
