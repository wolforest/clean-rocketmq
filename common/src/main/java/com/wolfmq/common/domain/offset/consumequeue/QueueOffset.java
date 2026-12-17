package com.wolfmq.common.domain.offset.consumequeue;

import com.wolfmq.common.foundation.constant.MQConstants;
import java.io.Serializable;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import lombok.Data;

@Data
public class QueueOffset implements Serializable {
    private final int shardNumber;
    private final AtomicLong queueOffset;
    private final AtomicLong[] commitOffsets;

    public QueueOffset(int shardNumber) {
        this.shardNumber = shardNumber;
        queueOffset = new AtomicLong(0);
        commitOffsets = new AtomicLong[shardNumber];
    }

    public long assign() {
        return queueOffset.incrementAndGet();
    }

    public long assign(int num) {
        return queueOffset.addAndGet(num);
    }


    public void updateQueueOffset(long queueOffset) {
        this.queueOffset.set(queueOffset);
    }

    public long getQueueOffset() {
        return queueOffset.get();
    }

    public long updateCommitOffset(int shardId, Long commitOffset) {
        validateShardId(shardId);

        if (commitOffsets[shardId] == null) {
            commitOffsets[shardId] = new AtomicLong(commitOffset);
            return commitOffset;
        }

        return commitOffsets[shardId].accumulateAndGet(commitOffset, Math::max);
    }

    public boolean reachesCommitOffset(int shardId, Long commitOffset) {
        validateShardId(shardId);

        // no record for the shard yet: every offset has reached it
        if (commitOffsets[shardId] == null) {
            return true;
        }

        return commitOffset >= commitOffsets[shardId].get();
    }

    public String getSnapshot() {
        String offsets = Arrays.stream(commitOffsets)
            .map(o -> String.valueOf(o.get()))
            .collect(Collectors.joining(MQConstants.ARRAY_SEPARATOR));

        return queueOffset.get() + MQConstants.ARRAY_SEPARATOR + offsets;
    }

    public void restoreFrom(String snapshot) {
        String[] offsets = snapshot.split(MQConstants.ARRAY_SEPARATOR);
        queueOffset.set(Long.parseLong(offsets[0]));

        for (int i = 0; i < commitOffsets.length && i + 1 < offsets.length; i++) {
            long value = Long.parseLong(offsets[i + 1]);
            if (commitOffsets[i] == null) {
                commitOffsets[i] = new AtomicLong(value);
            } else {
                commitOffsets[i].set(value);
            }
        }
    }

    private void validateShardId(int shardId) {
        if (shardId < 0 || shardId >= shardNumber) {
            throw new IllegalArgumentException("Invalid shardId: " + shardId);
        }
    }

}
