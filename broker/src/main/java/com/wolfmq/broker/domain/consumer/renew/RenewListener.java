package com.wolfmq.broker.domain.consumer.renew;

import com.wolfmq.broker.domain.consumer.ack.InvisibleService;
import com.wolfmq.common.domain.consumer.receipt.EventListener;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.domain.consumer.ack.broker.AckResult;
import com.wolfmq.common.domain.consumer.ack.broker.InvisibleRequest;
import com.wolfmq.common.domain.consumer.receipt.MessageReceipt;
import com.wolfmq.common.domain.consumer.receipt.ReceiptHandleGroupKey;
import com.wolfmq.common.domain.consumer.revive.RenewEvent;
import java.util.concurrent.CompletableFuture;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class RenewListener implements EventListener<RenewEvent> {
    private InvisibleService invisibleService;

    public RenewListener() {
    }

    public RenewListener(InvisibleService invisibleService) {
        this.invisibleService = invisibleService;
    }

    public void inject(InvisibleService invisibleService) {
        this.invisibleService = invisibleService;
    }

    @Override
    public void fire(RenewEvent event) {
        if (invisibleService == null) {
            IllegalStateException error = new IllegalStateException("InvisibleService is not injected yet");
            log.error("handle renew event failed", error);
            event.getFuture().completeExceptionally(error);
            return;
        }

        RequestContext context = createContext(event);
        InvisibleRequest request = createInvisibleRequest(event, context);

        invisibleService.changeInvisible(request)
            .whenComplete((ackResult, throwable) -> {
                if (throwable != null) {
                    event.getFuture().completeExceptionally(throwable);
                    return;
                }

                event.getFuture().complete(ackResult);
            });
    }

    public void fireClearEvent(
        long renewTime,
        MessageReceipt receipt,
        ReceiptHandleGroupKey key
    ) {
        fireClearEvent(renewTime, receipt, key, new CompletableFuture<>());
    }

    public void fireClearEvent(
        long renewTime,
        MessageReceipt receipt,
        ReceiptHandleGroupKey key,
        CompletableFuture<AckResult> future
    ) {
        RenewEvent event = RenewEvent.builder()
            .key(key)
            .messageReceipt(receipt)
            .future(new CompletableFuture<>())
            .eventType(RenewEvent.EventType.CLEAR_GROUP)
            .renewTime(renewTime)
            .build();

        this.fire(event);
    }

    public void fireRenewEvent(
        long renewTime,
        MessageReceipt receipt,
        ReceiptHandleGroupKey key,
        CompletableFuture<AckResult> future
    ) {
        RenewEvent event = RenewEvent.builder()
            .key(key)
            .future(future)
            .renewTime(renewTime)
            .messageReceipt(receipt)
            .eventType(RenewEvent.EventType.RENEW)
            .build();

        this.fire(event);
    }

    public void fireStopRenewEvent(
        long renewTime,
        MessageReceipt receipt,
        ReceiptHandleGroupKey key,
        CompletableFuture<AckResult> future
    ) {
        RenewEvent event = RenewEvent.builder()
            .key(key)
            .future(future)
            .renewTime(renewTime)
            .messageReceipt(receipt)
            .eventType(RenewEvent.EventType.STOP_RENEW)
            .build();

        this.fire(event);
    }

    private InvisibleRequest createInvisibleRequest(RenewEvent event, RequestContext context) {
        MessageReceipt receipt = event.getMessageReceiptHandle();

        return InvisibleRequest.builder()
            .requestContext(context)
            .messageId(receipt.getMessageId())
            .topicName(receipt.getTopic())
            .groupName(receipt.getGroup())
            .invisibleTime(event.getRenewTime())
            .build();
    }

    private RequestContext createContext(RenewEvent event) {
        RequestContext context = RequestContext.create(
            event.getEventType().name()
        );
        context.setChannel(event.getKey().getChannel());

        return context;
    }
}
