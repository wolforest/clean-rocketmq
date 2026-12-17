package com.wolfmq.common.domain.offset.index;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.common.domain.offset.checkpoint.store.CheckpointStore;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public class IndexOffsetManager implements Lifecycle {
    private static final int DEFAULT_SHARD_NUMBER = 100;
    /**
     * queue and index share the checkpoint snapshot map (topic@queueId keys),
     * so the single index snapshot lives under its own topic key
     */
    private static final String SNAPSHOT_TOPIC = "index";

    private final int shardNumber;
    private final CheckpointStore checkpoint;
    private final IndexOffset indexOffset;

    public IndexOffsetManager(CheckpointStore checkpoint) {
        this(checkpoint, DEFAULT_SHARD_NUMBER);
    }

    public IndexOffsetManager(CheckpointStore checkpoint, int shardNumber) {
        this.shardNumber = shardNumber;
        this.checkpoint = checkpoint;
        this.indexOffset = new IndexOffset(shardNumber);
    }

    public long assign() {
        return indexOffset.assign();
    }

    public long assign(int num) {
        return indexOffset.assign(num);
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
        long[] minimums = new long[shardNumber];
        Arrays.fill(minimums, Long.MAX_VALUE);

        AtomicLong[] commitOffsets = indexOffset.getCommitOffsets();
        for (int shardId = 0; shardId < shardNumber; shardId++) {
            AtomicLong commitOffset = commitOffsets[shardId];
            if (null == commitOffset) {
                continue;
            }

            minimums[shardId] = commitOffset.get();
        }

        return minimums;
    }

    public String getSnapshot() {
        return indexOffset.getSnapshot();
    }

    public void saveSnapshot() {
        checkpoint.saveQueueSnapshot(SNAPSHOT_TOPIC, 0, getSnapshot());
    }

    public void loadSnapshot() {
        String snapshot = checkpoint.getQueueSnapshot(SNAPSHOT_TOPIC, 0);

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
