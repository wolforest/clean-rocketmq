package com.wolfmq.broker.domain.transaction;

import com.wolfmq.broker.domain.transaction.receipt.Receipt;
import com.wolfmq.broker.domain.transaction.receipt.ReceiptRegistry;
import com.wolfmq.broker.domain.transaction.service.CommitService;
import com.wolfmq.broker.domain.transaction.service.PrepareService;
import com.wolfmq.broker.domain.transaction.service.RollbackService;
import com.wolfmq.broker.domain.transaction.service.SubscribeService;
import com.wolfmq.common.domain.transaction.TransactionType;
import com.wolfmq.common.foundation.constant.code.InvalidCode;
import com.wolfmq.common.foundation.exception.InvalidRequestException;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.transaction.SubmitRequest;
import com.wolfmq.common.domain.transaction.CommitResult;
import java.util.concurrent.CompletableFuture;

public class Transaction {
    private final ReceiptRegistry receiptRegistry;
    private final SubscribeService subscribeService;
    private final PrepareService prepareService;
    private final CommitService commitService;
    private final RollbackService rollbackService;

    public Transaction(
        ReceiptRegistry receiptRegistry,
        SubscribeService subscribeService,
        PrepareService prepareService,
        CommitService commitService,
        RollbackService rollbackService
    ) {
        this.receiptRegistry = receiptRegistry;
        this.subscribeService = subscribeService;
        this.prepareService = prepareService;
        this.commitService = commitService;
        this.rollbackService = rollbackService;
    }
    public void subscribe(RequestContext context, String topicName, String groupName) {
        subscribeService.subscribe(context, topicName, groupName);
    }

    public CompletableFuture<EnqueueResult> prepare(RequestContext context, MessageBO messageBO) {
        return prepareService.prepare(context, messageBO);
    }

    public CompletableFuture<CommitResult> submit(SubmitRequest request) {
        getReceipt(request);

        if (request.getTransactionType() == TransactionType.COMMIT) {
            return commit(request);
        }

        return rollback(request);
    }

    public CompletableFuture<CommitResult> commit(SubmitRequest request) {
        return commitService.commit(request);
    }

    public CompletableFuture<CommitResult> rollback(SubmitRequest request) {
        return rollbackService.rollback(request);
    }

    private void getReceipt(SubmitRequest request) {
        Receipt receipt = receiptRegistry.poll(
            request.getProducerGroup(),
            request.getTransactionId()
        );

        if (receipt == null) {
            throw new InvalidRequestException(
                InvalidCode.INVALID_TRANSACTION_ID,
                "can't find transaction receipt"
            );
        }

        request.setStoreGroup(receipt.getStoreGroup());
        request.setMessageId(receipt.getMessageId());
        request.setCommitOffset(receipt.getCommitOffset());
        request.setQueueOffset(receipt.getQueueOffset());
    }
}
