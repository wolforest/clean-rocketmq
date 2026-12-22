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

        indexOffset = new AtomicLong(-1);
        commitOffsets = new AtomicLong[shardNumber];

        initialize();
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

        return commitOffset > commitOffsets[shardId].get();
    }

    /**
     * the snapshot's index offset is the index behind the last handed-out one
     * (exclusive): the in-memory counter keeps the last handed-out index
     * (inclusive) and the persistence boundary translates by one.
     */
    public String getSnapshot() {
        String offsets = Arrays.stream(commitOffsets)
            .map(o -> o == null ? "" : String.valueOf(o.get()))
            .collect(Collectors.joining(MQConstants.ARRAY_SEPARATOR));

        long saved = indexOffset.get() < 0 ? -1 : indexOffset.get() + 1;
        return saved + MQConstants.ARRAY_SEPARATOR + offsets;
    }

    public void restoreFrom(String snapshot) {
        String[] offsets = snapshot.split(MQConstants.ARRAY_SEPARATOR, -1);
        long saved = Long.parseLong(offsets[0]);
        indexOffset.set(saved <= 0 ? -1 : saved - 1);

        for (int i = 0; i < commitOffsets.length && i + 1 < offsets.length; i++) {
            String value = offsets[i + 1];
            if (value.isEmpty()) {
                continue;
            }

            long offset = Long.parseLong(value);
            if (commitOffsets[i] == null) {
                commitOffsets[i] = new AtomicLong(offset);
            } else {
                commitOffsets[i].set(offset);
            }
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
