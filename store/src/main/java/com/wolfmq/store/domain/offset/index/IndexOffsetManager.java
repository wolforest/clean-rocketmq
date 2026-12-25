package com.wolfmq.store.domain.offset.index;

import cn.coderule.common.arch.component.Lifecycle;
import cn.coderule.common.util.lang.text.StringUtil;
import com.wolfmq.store.domain.offset.checkpoint.store.CheckpointStore;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public class IndexOffsetManager implements Lifecycle {
    private final CheckpointStore checkpoint;
    private final IndexOffset indexOffset;

    public IndexOffsetManager(CheckpointStore checkpoint, int shardNumber) {
        this.checkpoint = checkpoint;
        this.indexOffset = new IndexOffset(shardNumber);
    }

    public long assign() {
        return indexOffset.assign();
    }

    /**
     * the unit with this index is on disk: the counter moves to it, repeated
     * or replayed writes are idempotent
     */
    public long advance(long offset) {
        return indexOffset.advance(offset);
    }

    public void updateIndexOffset(long indexOffset) {
        this.indexOffset.updateIndexOffset(indexOffset);
    }

    public long getIndexOffset() {
        return indexOffset.getIndexOffset();
    }

    public long updateCommitOffset(int shardId, long commitOffset) {
        return indexOffset.updateCommitOffset(shardId, commitOffset);
    }

    public boolean reachesCommitOffset(int shardId, long commitOffset) {
        return indexOffset.reachesCommitOffset(shardId, commitOffset);
    }

    /**
     * per-shard commit offsets of the index;
     * shards with no record come back as Long.MAX_VALUE
     */
    public long[] getMinCommitOffsets() {
        int shardNumber = indexOffset.getShardNumber();
        long[] minimums = new long[shardNumber];
        Arrays.fill(minimums, Long.MAX_VALUE);

        AtomicLong[] commitOffsets = indexOffset.getCommitOffsets();
        for (int shardId = 0; shardId < shardNumber; shardId++) {
            long commitOffset = commitOffsets[shardId].get();
            if (commitOffset < 0) {
                continue;
            }

            minimums[shardId] = commitOffset;
        }

        return minimums;
    }

    public String getSnapshot() {
        return indexOffset.getSnapshot();
    }

    public void saveSnapshot() {
        checkpoint.saveIndexSnapshot(getSnapshot());
    }

    public void saveSnapshot(String snapshot) {
        checkpoint.saveIndexSnapshot(snapshot);
    }

    @Override
    public void initialize() {
        String snapshot = checkpoint.getIndexSnapshot();

        if (StringUtil.notBlank(snapshot)) {
            indexOffset.restoreFrom(snapshot);
        }
    }

    @Override
    public void start() throws Exception {
    }

    @Override
    public void shutdown() throws Exception {

    }
}
