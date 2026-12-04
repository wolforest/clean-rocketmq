package com.wolfmq.store.domain.messagequeue.offset;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.MetaConfig;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.messagequeue.dto.DequeueRequest;
import com.wolfmq.common.domain.messagequeue.dto.DequeueResult;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;

public class NextOffsetSetter {
    private final StoreConfig storeConfig;
    private final ConsumeQueueFacade consumeQueue;

    public NextOffsetSetter(StoreConfig storeConfig, ConsumeQueueFacade consumeQueue) {
        this.storeConfig = storeConfig;
        this.consumeQueue = consumeQueue;
    }

    public void set(DequeueRequest request, DequeueResult result) {
        if (!consumeQueue.existsQueue(request.getTopicName(), request.getQueueId())) {
            setOffsetIfQueueNotExists(request, result);
            return;
        }

        setMinOffset(request, result);
        setMaxOffset(request, result);

//        if (0 == result.getMaxOffset()) {
//            setOffsetIfQueueEmpty(request, result);
//            return;
//        }
//
//        if (request.getOffset() < result.getMinOffset()) {
//            setOffsetIfOffsetSmaller(request, result);
//            return;
//        }
//
//        if (request.getOffset() == result.getMaxOffset()) {
//            setOffsetIfOffsetEqualMax(request, result);
//            return;
//        }
//
//        if (request.getOffset() > result.getMaxOffset()) {
//            setOffsetIfOffsetBigger(request, result);
//            return;
//        }
//
//        if (result.isEmpty()) {
//            setOffsetIfResultEmpty(request, result);
//            return;
//        }

        setOffsetByMessageList(request, result);
    }

    private void setMinOffset(DequeueRequest request, DequeueResult result) {
        long offset = consumeQueue.getMinOffset(
            request.getTopicName(),
            request.getQueueId()
        );

        result.setMinOffset(offset);
    }

    private void setMaxOffset(DequeueRequest request, DequeueResult result) {
        long offset = consumeQueue.getMaxOffset(
            request.getTopicName(),
            request.getQueueId()
        );

        result.setMaxOffset(offset);
    }

    private long correctNextOffset(long oldOffset, long newOffset) {
        MetaConfig metaConfig = storeConfig.getMeta();

        if (storeConfig.isMaster() || metaConfig.isEnableOffsetCheckInSlave()) {
            return newOffset;
        }

        return oldOffset;
    }

    private void setOffsetIfQueueNotExists(DequeueRequest request, DequeueResult result) {
        result.setStatus(MessageStatus.NO_MATCHED_LOGIC_QUEUE);
        result.setMinOffset(0);
        result.setMaxOffset(0);

        result.setNextOffset(
            correctNextOffset(request.getOffset(), 0)
        );
    }

    private void setOffsetIfQueueEmpty(DequeueRequest request, DequeueResult result) {
        result.setStatus(MessageStatus.NO_MESSAGE_IN_QUEUE);

        result.setNextOffset(
            correctNextOffset(request.getOffset(), 0)
        );
    }

    private void setOffsetIfResultEmpty(DequeueRequest request, DequeueResult result) {
        result.setStatus(MessageStatus.OFFSET_FOUND_NULL);

        long rolledOffset = consumeQueue.rollToOffset(
            request.getTopicName(),
            request.getQueueId(),
            request.getOffset()
        );

        result.setNextOffset(
            correctNextOffset(request.getOffset(), rolledOffset)
        );
    }

    private void setOffsetIfOffsetSmaller(DequeueRequest request, DequeueResult result) {
        result.setStatus(MessageStatus.OFFSET_TOO_SMALL);

        result.setNextOffset(
            correctNextOffset(request.getOffset(), result.getMinOffset())
        );
    }

    private void setOffsetIfOffsetBigger(DequeueRequest request, DequeueResult result) {
        result.setStatus(MessageStatus.OFFSET_OVERFLOW_BADLY);

        result.setNextOffset(
            correctNextOffset(request.getOffset(), result.getMaxOffset())
        );
    }

    private void setOffsetIfOffsetEqualMax(DequeueRequest request, DequeueResult result) {
        result.setStatus(MessageStatus.OFFSET_OVERFLOW_ONE);

        result.setNextOffset(
            request.getOffset()
        );
    }

    private void setOffsetByMessageList(DequeueRequest request, DequeueResult result) {
        if (result.isEmpty()) {
            // keep the requested offset for an empty queue,
            // otherwise an empty queue would advance its offset to 1
            result.setNextOffset(request.getOffset());
            return;
        }

        long maxOffset = 0;

        for (MessageBO messageBO : result.getMessageList()) {
            maxOffset = Math.max(maxOffset, messageBO.getQueueOffset());
        }

        result.setNextOffset(maxOffset + 1);
    }

}
