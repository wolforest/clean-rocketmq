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

        queueOffset = new AtomicLong(-1);
        commitOffsets = new AtomicLong[shardNumber];

        initialize();
    }

    /**
     * read-only: the index the next unit will take (counter + 1); the counter
     * is advanced when the unit is written (advance)
     */
    public long assign() {
        return queueOffset.get() + 1;
    }

    /**
     * the unit with this index is on disk: the counter moves to it, repeated
     * or replayed writes are idempotent
     */
    public long advance(long offset) {
        return queueOffset.accumulateAndGet(offset, Math::max);
    }

    public void updateQueueOffset(long queueOffset) {
        this.queueOffset.set(queueOffset);
    }

    public long getQueueOffset() {
        return queueOffset.get();
    }

    public long updateCommitOffset(int shardId, Long commitOffset) {
        validateShardId(shardId);

        return commitOffsets[shardId].accumulateAndGet(commitOffset, Math::max);
    }

    public boolean reachesCommitOffset(int shardId, Long commitOffset) {
        validateShardId(shardId);

        long lastCommitOffset = commitOffsets[shardId].get();
        if (lastCommitOffset < 0) {
            return true;
        }

        return commitOffset > lastCommitOffset;
    }

    /**
     * the snapshot's queue offset is the index of the last handed-out unit
     * (inclusive), -1 when none was handed out
     */
    public String getSnapshot() {
        String offsets = Arrays.stream(commitOffsets)
            .map(o -> String.valueOf(o.get()))
            .collect(Collectors.joining(MQConstants.ARRAY_SEPARATOR));

        return queueOffset.get() + MQConstants.ARRAY_SEPARATOR + offsets;
    }

    public void restoreFrom(String snapshot) {
        String[] offsets = snapshot.split(MQConstants.ARRAY_SEPARATOR, -1);
        queueOffset.set(Long.parseLong(offsets[0]));

        for (int i = 0; i < commitOffsets.length && i + 1 < offsets.length; i++) {
            String value = offsets[i + 1];
            if (value.isEmpty()) {
                continue;
            }

            long offset = Long.parseLong(value);
            commitOffsets[i].set(offset);
        }
    }

    private void validateShardId(int shardId) {
        if (shardId < 0 || shardId >= shardNumber) {
            throw new IllegalArgumentException("Invalid shardId: " + shardId);
        }
    }

    private void initialize() {
        for (int i = 0; i < shardNumber; i++) {
            commitOffsets[i] = new AtomicLong(-1);
        }
    }

}
