package com.wolfmq.common.domain.consumequeue;

import java.io.Serializable;
import java.nio.ByteBuffer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class QueueUnit implements Serializable {
    private long queueOffset;

    private long commitOffset;
    private int messageSize;
    @Builder.Default
    private short batchNum = 1;

    private long tagsCode;
    private ByteBuffer buffer;

    private int unitSize;

    public boolean isValid() {
        return commitOffset >= 0
            && queueOffset >= 0
            && messageSize > 0
            && messageSize != Integer.MAX_VALUE;
    }

    public boolean isEmpty() {
        return commitOffset == 0 && messageSize == 0;
    }
}
