package com.wolfmq.store.domain.messagequeue.ack;

import com.wolfmq.common.foundation.lock.queue.DequeueLock;
import com.wolfmq.common.domain.offset.ConsumerOffsetService;
import com.wolfmq.common.domain.meta.service.ConsumeOrderService;
import com.wolfmq.common.domain.consumer.ack.AckConverter;
import com.wolfmq.common.domain.consumer.ack.AckInfo;
import com.wolfmq.common.domain.consumer.ack.broker.AckResult;
import com.wolfmq.common.domain.consumer.ack.store.AckMessage;
import com.wolfmq.common.domain.consumer.consume.InflightCounter;
import com.wolfmq.common.domain.meta.order.OrderRequest;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class AckOffset {
    private final DequeueLock dequeueLock;
    private final ConsumerOffsetService consumerOffsetService;
    private final ConsumeOrderService consumeOrderService;
    private final InflightCounter inflightCounter;

    public AckOffset(
        DequeueLock dequeueLock,
        InflightCounter inflightCounter,
        ConsumerOffsetService consumerOffsetService,
        ConsumeOrderService consumeOrderService
    ) {
        this.dequeueLock = dequeueLock;
        this.consumerOffsetService = consumerOffsetService;
        this.consumeOrderService = consumeOrderService;
        this.inflightCounter = inflightCounter;
    }

    public void ack(AckMessage ackMessage) {
        if (!ackMessage.isConsumeOrderly()) return;
        if (isOffsetOld(ackMessage)) return;

        lock(ackMessage);
        try {
            updateOffset(ackMessage);
            decreaseCounter(ackMessage);
        } finally {
            unlock(ackMessage);
        }
    }

    public AckResult changeInvisible(AckMessage ackMessage) {
        if (!ackMessage.isConsumeOrderly()) return AckResult.failure();
        if (isOffsetOld(ackMessage)) return AckResult.failure();

        lock(ackMessage);
        try {
            return changeInvisibleWithLock(ackMessage);
        } finally {
            unlock(ackMessage);
        }
    }

    public AckResult changeInvisibleWithLock(AckMessage ackMessage) {
        return null;
    }

    private boolean isOffsetOld(AckMessage ackMessage) {
        AckInfo ackInfo = ackMessage.getAckInfo();
        long ackOffset = ackInfo.getAckOffset();

        long offset = consumerOffsetService.getOffset(
            ackInfo.getConsumerGroup(),
            ackInfo.getTopic(),
            ackInfo.getQueueId()
        );

        return ackOffset < offset;
    }

    private void updateOffset(AckMessage ackMessage) {
        if (isOffsetOld(ackMessage)) {
            return;
        }

        OrderRequest request = AckConverter.toOrderRequest(ackMessage);
        long nextOffset = consumeOrderService.commit(request);
        if (nextOffset < 0) {
            log.warn("commit order failed, request: {}", request);
            return;
        }

        AckInfo ackInfo = ackMessage.getAckInfo();
        updateOffset(ackInfo, nextOffset);
    }

    private void updateOffset(AckInfo ackInfo, long nextOffset) {
        boolean hasResetOffset = consumerOffsetService.containsResetOffset(
            ackInfo.getConsumerGroup(),
            ackInfo.getTopic(),
            ackInfo.getQueueId()
        );

        if (hasResetOffset) {
            return;
        }

        consumerOffsetService.putOffset(
            ackInfo.getConsumerGroup(),
            ackInfo.getTopic(),
            ackInfo.getQueueId(),
            nextOffset
        );
    }

    private void decreaseCounter(AckMessage ackMessage) {
        AckInfo ackInfo = ackMessage.getAckInfo();
        inflightCounter.decrement(
            ackInfo.getTopic(),
            ackInfo.getConsumerGroup(),
            ackInfo.getPopTime(),
            ackInfo.getQueueId(),
            1
        );
    }

    private void lock(AckMessage ackMessage) {
        AckInfo ackInfo = ackMessage.getAckInfo();
        dequeueLock.lock(
            ackInfo.getTopic(),
            ackInfo.getConsumerGroup(),
            ackInfo.getQueueId()
        );
    }

    private void unlock(AckMessage ackMessage) {
        AckInfo ackInfo = ackMessage.getAckInfo();
        dequeueLock.unlock(
            ackInfo.getTopic(),
            ackInfo.getConsumerGroup(),
            ackInfo.getQueueId()
        );
    }
}
