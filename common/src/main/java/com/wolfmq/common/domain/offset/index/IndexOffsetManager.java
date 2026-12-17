package com.wolfmq.common.domain.offset.index;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.common.domain.offset.checkpoint.store.CheckpointStore;
import com.wolfmq.common.domain.offset.utils.KeyUtils;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

public class IndexOffsetManager implements Lifecycle {
    private static final int DEFAULT_SHARD_NUMBER = 100;
    /**
     * queue and index share the checkpoint snapshot map (topic@queueId keys),
     * so index snapshots live under a prefixed topic to keep the namespaces apart
     */
    private static final String SNAPSHOT_TOPIC_PREFIX = "index:";

    private final int shardNumber;
    private final CheckpointStore checkpoint;
    private final ConcurrentMap<String, IndexOffset> indexMap;

    public IndexOffsetManager(CheckpointStore checkpoint) {
        this(checkpoint, DEFAULT_SHARD_NUMBER);
    }

    public IndexOffsetManager(CheckpointStore checkpoint, int shardNumber) {
        this.shardNumber = shardNumber;
        this.checkpoint = checkpoint;
        this.indexMap = new ConcurrentHashMap<>(1024);
    }

    public long assign(String topic, int queueId) {
        return assign(topic, queueId, 1);
    }

    public long assign(String topic, int queueId, int num) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        ).assign(num);
    }

    public void updateIndexOffset(String topic, int queueId, long indexOffset) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        ).updateIndexOffset(indexOffset);
    }

    public Long getIndexOffset(String topic, int queueId) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        ).getIndexOffset();
    }

    public void updateCommitOffset(String topic, int queueId, int shardId, long commitOffset) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        ).updateCommitOffset(shardId, commitOffset);
    }

    public boolean reachesCommitOffset(String topic, int queueId, int shardId, long commitOffset) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        ).reachesCommitOffset(shardId, commitOffset);
    }

    /**
     * per-shard minimum of all queues' commit offsets;
     * shards that no queue has recorded come back as Long.MAX_VALUE
     */
    public long[] getMinCommitOffsets() {
        long[] minimums = new long[shardNumber];
        Arrays.fill(minimums, Long.MAX_VALUE);

        for (IndexOffset indexOffset : indexMap.values()) {
            AtomicLong[] commitOffsets = indexOffset.getCommitOffsets();
            int length = Math.min(commitOffsets.length, shardNumber);
            for (int shardId = 0; shardId < length; shardId++) {
                AtomicLong commitOffset = commitOffsets[shardId];
                if (null == commitOffset) {
                    continue;
                }

                minimums[shardId] = Math.min(minimums[shardId], commitOffset.get());
            }
        }

        return minimums;
    }

    public String getSnapshot(String topic, int queueId) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        ).getSnapshot();
    }

    public void saveSnapshot(String topic, int queueId, String snapshot) {
        checkpoint.saveQueueSnapshot(SNAPSHOT_TOPIC_PREFIX + topic, queueId, snapshot);
    }

    public void loadSnapshot(String topic, int queueId) {
        String snapshot = checkpoint.getQueueSnapshot(SNAPSHOT_TOPIC_PREFIX + topic, queueId);

        String key = KeyUtils.buildQueueKey(topic, queueId);
        IndexOffset indexOffset = indexMap.computeIfAbsent(
            key, _ -> new IndexOffset(shardNumber)
        );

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
