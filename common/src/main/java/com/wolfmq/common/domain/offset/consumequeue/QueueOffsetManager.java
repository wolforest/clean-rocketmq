package com.wolfmq.common.domain.offset.consumequeue;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.lang.type.Pair;
import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.common.domain.offset.checkpoint.store.CheckpointStore;
import com.wolfmq.common.domain.offset.utils.KeyUtils;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

public class QueueOffsetManager implements Lifecycle {
    private static final int DEFAULT_SHARD_NUMBER = 100;

    private final int shardNumber;
    private final CheckpointStore checkpoint;
    private final ConcurrentMap<String, QueueOffset> queueMap;

    public QueueOffsetManager(CheckpointStore checkpoint) {
        this(checkpoint, DEFAULT_SHARD_NUMBER);
    }

    public QueueOffsetManager(CheckpointStore checkpoint, int shardNumber) {
        this.shardNumber = shardNumber;
        this.checkpoint = checkpoint;
        this.queueMap = new ConcurrentHashMap<>(1024);
    }

    public long assign(String topic, int queueId) {
        return assign(topic, queueId, 1);
    }

    public long assign(String topic, int queueId, int num) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return queueMap.computeIfAbsent(
            key, _ -> new QueueOffset(shardNumber)
        ).assign(num);
    }

    public void updateQueueOffset(String topic, int queueId, long queueOffset) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        queueMap.computeIfAbsent(
            key, _ -> new QueueOffset(shardNumber)
        ).updateQueueOffset(queueOffset);
    }

    public Long getQueueOffset(String topic, int queueId) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return queueMap.computeIfAbsent(
            key, _ -> new QueueOffset(shardNumber)
        ).getQueueOffset();
    }

    public void updateCommitOffset(String topic, int queueId, int shardId, long commitOffset) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        queueMap.computeIfAbsent(
            key, _ -> new QueueOffset(shardNumber)
        ).updateCommitOffset(shardId, commitOffset);
    }

    /**
     * per-shard minimum of all queues' commit offsets;
     * shards that no queue has recorded come back as Long.MAX_VALUE
     */
    public Long[] getMinCommitOffsets() {
        Long[] minimums = new Long[shardNumber];
        Arrays.fill(minimums, null);

        for (QueueOffset queueOffset : queueMap.values()) {
            AtomicLong[] commitOffsets = queueOffset.getCommitOffsets();

            for (int shardId = 0; shardId < shardNumber; shardId++) {
                AtomicLong commitOffset = commitOffsets[shardId];
                if (null == commitOffset) {
                    continue;
                }

                if (null == minimums[shardId]) {
                    minimums[shardId] = commitOffset.get();
                    continue;
                }

                minimums[shardId] = Math.min(minimums[shardId], commitOffset.get());
            }
        }

        return minimums;
    }

    public boolean reachesCommitOffset(String topic, int queueId, int shardId, long commitOffset) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return queueMap.computeIfAbsent(
            key, _ -> new QueueOffset(shardNumber)
        ).reachesCommitOffset(shardId, commitOffset);
    }

    public String getSnapshot(String topic, int queueId) {
        String key = KeyUtils.buildQueueKey(topic, queueId);

        return queueMap.computeIfAbsent(
            key, _ -> new QueueOffset(shardNumber)
        ).getSnapshot();
    }

    public void saveSnapshot(String topic, int queueId, String snapshot) {
        checkpoint.saveQueueSnapshot(topic, queueId, snapshot);
    }

    @Override
    public void initialize() throws Exception {
        Map<String, String> map = checkpoint.getQueueSnapshotMap();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            String snapshot = entry.getValue();
            if (StringUtil.isBlank(snapshot)) {
                continue;
            }

            QueueOffset queueOffset = queueMap.get(entry.getKey());
            if (null != queueOffset) {
                queueOffset.restoreFrom(snapshot);
            }
        }
    }

    @Override
    public void start() throws Exception {
    }

    @Override
    public void shutdown() throws Exception {

    }
}
