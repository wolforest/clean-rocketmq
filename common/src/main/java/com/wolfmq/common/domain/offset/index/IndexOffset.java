package com.wolfmq.common.domain.offset.index;

import com.wolfmq.common.foundation.constant.MQConstants;
import java.io.Serializable;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import lombok.Data;

@Data
public class IndexOffset implements Serializable {
    private final int shardNumber;
    private final AtomicLong indexOffset;
    private final AtomicLong[] commitOffsets;

    public IndexOffset(int shardNumber) {
        this.shardNumber = shardNumber;
        indexOffset = new AtomicLong(0);
        commitOffsets = new AtomicLong[shardNumber];
    }

    public long assign() {
        return indexOffset.incrementAndGet();
    }

    public long assign(int num) {
        return indexOffset.addAndGet(num);
    }


    public void updateIndexOffset(long indexOffset) {
        this.indexOffset.set(indexOffset);
    }

    public long getIndexOffset() {
        return indexOffset.get();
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

        return indexOffset.get() + MQConstants.ARRAY_SEPARATOR + offsets;
    }

    public void restoreFrom(String snapshot) {
        String[] offsets = snapshot.split(MQConstants.ARRAY_SEPARATOR);
        indexOffset.set(Long.parseLong(offsets[0]));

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
