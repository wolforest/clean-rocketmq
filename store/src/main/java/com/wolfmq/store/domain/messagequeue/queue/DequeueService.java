package com.wolfmq.store.domain.messagequeue.queue;

import com.wolfmq.common.config.business.MessageConfig;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.foundation.exception.DequeueException;
import com.wolfmq.common.domain.meta.service.ConsumeOrderService;
import com.wolfmq.common.domain.consumer.consume.InflightCounter;
import com.wolfmq.common.domain.messagequeue.dto.DequeueRequest;
import com.wolfmq.common.domain.messagequeue.dto.DequeueResult;
import com.wolfmq.common.foundation.lock.queue.DequeueLock;
import com.wolfmq.common.domain.consumer.consume.pop.checkpoint.PopCheckPoint;
import com.wolfmq.common.domain.consumer.consume.pop.helper.PopConverter;
import com.wolfmq.common.domain.meta.order.OrderRequest;
import com.wolfmq.store.domain.messagequeue.ack.AckService;
import com.wolfmq.store.domain.messagequeue.offset.OffsetService;
import java.util.concurrent.CompletableFuture;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class DequeueService {
    private final StoreConfig storeConfig;
    private final DequeueLock dequeueLock;

    private final AckService ackService;
    private final MessageService messageService;
    private final OffsetService offsetService;
    private final InflightCounter inflightCounter;
    private final ConsumeOrderService consumeOrderService;

    public DequeueService(
        StoreConfig storeConfig,
        DequeueLock dequeueLock,
        MessageService messageService,
        AckService ackService,
        OffsetService offsetService,
        InflightCounter inflightCounter,
        ConsumeOrderService consumeOrderService
    ) {
        this.storeConfig = storeConfig;
        this.dequeueLock = dequeueLock;
        this.inflightCounter = inflightCounter;

        this.ackService = ackService;
        this.offsetService = offsetService;
        this.messageService = messageService;
        this.consumeOrderService = consumeOrderService;
    }

    public CompletableFuture<DequeueResult> dequeueAsync(DequeueRequest request) {
        DequeueResult result = dequeue(request);
        return CompletableFuture.completedFuture(result);
    }

    public DequeueResult dequeue(DequeueRequest request) {
        if (shouldSkip(request)) {
            return DequeueResult.flowControl();
        }
        if (!dequeueLock.tryLock(request)) {
            return DequeueResult.lockFailed();
        }

        try {
            return dequeueWithLock(request);
        } catch (DequeueException e) {
            return e.toResult();
        } catch (Throwable t) {
            return DequeueResult.unknownError(t);
        } finally {
            dequeueLock.unlock(request);
        }
    }

    private DequeueResult dequeueWithLock(DequeueRequest request) {
        getOffset(request);
        DequeueResult result = getMessage(request);
        updateOffset(request, result);
        addCheckpoint(request, result);
        increaseCounter(request, result);

        return result;
    }

    private boolean shouldSkip(DequeueRequest request) {
        if (hasTooManyInflightMessages(request)) {
            return true;
        }

        if (!request.isFifo()) {
            return false;
        }

        return isOrderQueueLocked(request);
    }

    private boolean isOrderQueueLocked(DequeueRequest request) {
        OrderRequest orderRequest = OrderRequest.builder()
            .topicName(request.getTopicName())
            .consumerGroup(request.getConsumerGroup())
            .queueId(request.getQueueId())
            .attemptId(request.getAttemptId())
            .invisibleTime(request.getInvisibleTime())
            .build();

        boolean hasLock = consumeOrderService.isLocked(orderRequest);
        if (hasLock) {
            return true;
        }

        inflightCounter.clear(
            request.getTopicName(),
            request.getConsumerGroup(),
            request.getQueueId()
        );
        return false;
    }

    private boolean hasTooManyInflightMessages(DequeueRequest request) {
        MessageConfig messageConfig = storeConfig.getMessage();
        if (!messageConfig.isEnablePopThreshold()) {
            return false;
        }

        long inflight = inflightCounter.get(
            request.getTopicName(), request.getConsumerGroup(), request.getQueueId()
        );

        boolean status = inflight > messageConfig.getPopInflightThreshold();
        if (status) {
            log.warn("Stop pop because too much message inflight,"
                    + "topic={}; group={}, queueId={}",
                request.getTopicName(), request.getConsumerGroup(), request.getQueueId()
            );
        }

        return status;
    }

    private void getOffset(DequeueRequest request) {
        long offset = offsetService.getOffset(request);
        request.setOffset(offset);
    }

    private DequeueResult getMessage(DequeueRequest request) {
        DequeueResult result = getMessageAndOffset(request);

        if (result.isOffsetIllegal()) {
            return regetMessage(request, result);
        }

        return result;
    }

    private DequeueResult regetMessage(DequeueRequest request, DequeueResult result) {
        if (!result.hasNextOffset()) {
            return result;
        }

        if (request.getOffset() == result.getNextOffset()) {
            return result;
        }

        offsetService.updateOffset(request, result);

        request.setOffset(result.getNextOffset());
        return getMessageAndOffset(request);
    }

    private DequeueResult getMessageAndOffset(DequeueRequest request) {
        DequeueResult result = messageService.get(request);
        offsetService.setNextOffset(request, result);

        return result;
    }

    private void updateOffset(DequeueRequest request, DequeueResult result) {
        if (request.getOffset() == result.getNextOffset()) {
            return;
        }

        offsetService.updateOffset(request, result);
    }

    private void increaseCounter(DequeueRequest request, DequeueResult result) {
        inflightCounter.increment(
            request.getTopicName(),
            request.getConsumerGroup(),
            request.getQueueId(),
            result.countMessage()
        );
    }

    private void addCheckpoint(DequeueRequest request, DequeueResult result) {
        if (!shouldStoreCheckpoint(request, result)) {
            return;
        }

        PopCheckPoint checkPoint = PopConverter.toCheckPoint(request, result);
        checkPoint.setBrokerName(storeConfig.getGroup());

        ackService.addCheckPoint(
            checkPoint,
            request.getReviveQueueId(),
            -1,
            result.getNextOffset()
        );
    }

    private boolean shouldStoreCheckpoint(DequeueRequest request, DequeueResult result) {
        if (request.isFifo()) {
            return false;
        }

        if (result.isEmpty()) {
            return false;
        }

        if (result.getNextOffset() < 0) {
            return false;
        }

        MessageStatus status = result.getStatus();
        return MessageStatus.NO_MATCHED_MESSAGE.equals(status)
            || MessageStatus.OFFSET_FOUND_NULL.equals(status)
            || MessageStatus.MESSAGE_WAS_REMOVING.equals(status)
            || MessageStatus.NO_MATCHED_LOGIC_QUEUE.equals(status)
            ;
    }
}
