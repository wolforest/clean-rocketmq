package com.wolfmq.broker.api;

import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.broker.domain.transaction.Transaction;
import com.wolfmq.common.domain.message.property.MessageSysFlag;
import com.wolfmq.common.foundation.constant.code.InvalidCode;
import com.wolfmq.common.foundation.exception.InvalidRequestException;
import com.wolfmq.common.domain.meta.topic.utils.TopicValidator;
import com.wolfmq.common.domain.transaction.SubmitRequest;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.domain.transaction.CommitResult;
import java.util.concurrent.CompletableFuture;

public class TransactionController {
    private final Transaction transaction;

    public TransactionController(Transaction transaction) {
        this.transaction = transaction;
    }

    public void subscribe(RequestContext context, String topicName, String groupName) {
        transaction.subscribe(context, topicName, groupName);
    }

    public CompletableFuture<CommitResult> submit(SubmitRequest request) {
        validate(request);

        if (!checkStatus(request)) {
            return CommitResult.failureFuture();
        }

        return transaction.submit(request);
    }

    private void validate(SubmitRequest request) {
        // validate topic
        TopicValidator.validateTopic(request.getTopicName());

        // validate transactionId: not blank
        if (StringUtil.isBlank(request.getTransactionId())) {
            throw new InvalidRequestException(
                InvalidCode.INVALID_TRANSACTION_ID,
                "transactionId is blank"
            );
        }
    }

    private boolean checkStatus(SubmitRequest request) {
        return switch (request.getTransactionFlag()) {
            case MessageSysFlag.COMMIT_MESSAGE, MessageSysFlag.ROLLBACK_MESSAGE -> true;
            default -> false;
        };
    }
}
