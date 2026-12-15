package com.wolfmq.store.domain.dispatcher.dispatch;

import com.wolfmq.common.domain.message.MessageBO;
import java.io.Serializable;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Data;

@Data
public class DecodeResult implements Serializable {
    private int shardId;
    private MessageBO[] messages;

    private final int size;
    private final AtomicInteger counter;


    public DecodeResult(int shardId, int size) {
        this.size = size;
        this.shardId = shardId;
        this.messages = new MessageBO[size];
        this.counter = new AtomicInteger(0);
    }

    public boolean addMessage(int index, MessageBO message) {
        this.messages[index] = message;
        this.counter.incrementAndGet();

        return isFinished();
    }

    public void reset(int shardId) {
        this.shardId = shardId;
        counter.set(0);

        Arrays.fill(messages, null);
    }

    public boolean isFinished() {
        if (counter.get() != size) {
            return false;
        }

        for (MessageBO message : messages) {
            if (message == null) {
                return false;
            }
        }

        return true;
    }
}
