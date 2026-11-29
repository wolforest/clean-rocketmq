
package com.wolfmq.common.domain.consumer.ack.broker;

import com.wolfmq.common.foundation.exception.BrokerException;
import com.wolfmq.common.domain.consumer.receipt.MessageIdReceipt;

public class BatchAckResult {

    private final MessageIdReceipt messageIdReceipt;
    private AckResult ackResult;
    private BrokerException brokerException;

    public BatchAckResult(MessageIdReceipt messageIdReceipt,
        AckResult ackResult) {
        this.messageIdReceipt = messageIdReceipt;
        this.ackResult = ackResult;
    }

    public BatchAckResult(MessageIdReceipt messageIdReceipt,
        BrokerException brokerException) {
        this.messageIdReceipt = messageIdReceipt;
        this.brokerException = brokerException;
    }

    public MessageIdReceipt getReceiptHandleMessage() {
        return messageIdReceipt;
    }

    public AckResult getAckResult() {
        return ackResult;
    }

    public BrokerException getBrokerException() {
        return brokerException;
    }
}
