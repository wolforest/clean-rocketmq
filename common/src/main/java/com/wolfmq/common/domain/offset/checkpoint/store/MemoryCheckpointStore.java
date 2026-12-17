package com.wolfmq.common.domain.offset.checkpoint.store;

import cn.coderule.common.util.lang.string.JSONUtil;
import cn.coderule.common.util.lang.string.StringUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.checkpoint.CheckpointService;
import com.wolfmq.common.domain.offset.utils.KeyUtils;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.LongAccumulator;
import lombok.Data;

@Data
public class MemoryCheckpointStore implements CheckpointService {
    private final int shardNumber;
    private final StoreConfig storeConfig;

    private final LongAccumulator[] masterOffsets;
    private final LongAccumulator[] commitOffsets;
    private final LongAccumulator[] dispatchedOffsets;

    /** single index snapshot, the index is process-wide */
    private volatile String indexSnapshot;

    /**
     * topicName@queueId -> snapshot
     * snapshot = queueOffset:shard1CommitOffset:shard2CommitOffset:...
     */
    private final ConcurrentMap<String, String> queueSnapshotMap;

    public MemoryCheckpointStore(StoreConfig storeConfig) {
        this.storeConfig = storeConfig;
        this.shardNumber = storeConfig.getCommit().getShardingNumber();

        masterOffsets = newAccumulators();
        commitOffsets = newAccumulators();
        dispatchedOffsets = newAccumulators();

        queueSnapshotMap = new ConcurrentHashMap<>(1024);
    }

    @Override
    public void updateCommitOffset(int shardId, long commitOffset) {
        commitOffsets[shardId].accumulate(commitOffset);
    }

    @Override
    public Long getCommitOffset(int shardId) {
        return commitOffsets[shardId].get();
    }

    @Override
    public void updateDispatchedOffset(int shardId, long commitOffset) {
        dispatchedOffsets[shardId].accumulate(commitOffset);
    }

    @Override
    public Long getDispatchedOffset(int shardId) {
        return dispatchedOffsets[shardId].get();
    }

    @Override
    public void updateMasterOffset(int shardId, long commitOffset) {
        masterOffsets[shardId].accumulate(commitOffset);
    }

    @Override
    public Long getMasterOffset(int shardId) {
        return masterOffsets[shardId].get();
    }

    @Override
    public String getQueueSnapshot(String topic, int queueId) {
        return queueSnapshotMap.get(
            KeyUtils.buildQueueKey(topic, queueId)
        );
    }

    @Override
    public void saveQueueSnapshot(String topic, int queueId, String snapshot) {
        queueSnapshotMap.put(
            KeyUtils.buildQueueKey(topic, queueId),
            snapshot
        );
    }

    @Override
    public String getIndexSnapshot() {
        return indexSnapshot;
    }

    @Override
    public void saveIndexSnapshot(String snapshot) {
        this.indexSnapshot = snapshot;
    }
    @Override
    public long[] getMasterOffsets() {
        return toValues(masterOffsets);
    }

    @Override
    public long[] getCommitOffsets() {
        return toValues(commitOffsets);
    }

    @Override
    public long[] getDispatchedOffsets() {
        return toValues(dispatchedOffsets);
    }

    @Override
    public Map<String, String> getQueueSnapshotMap() {
        return queueSnapshotMap;
    }

    /**
     * JSON form for persistence (narrow CheckpointRecord format).
     * the live shape must never hit the JSON mapper directly:
     * Jackson reads LongAccumulator.getThenReset as a property,
     * which is destructive and unparseable on the way back
     */
    public String serialize() {
        CheckpointRecord record = new CheckpointRecord();
        record.setShardOffsets(exportShardOffsets());
        record.setQueueSnapshotMap(queueSnapshotMap);
        record.setIndexSnapshot(indexSnapshot);

        return JSONUtil.toJSONString(record);
    }

    public void deserialize(String data) {
        if (StringUtil.isBlank(data)) {
            return;
        }

        CheckpointRecord record = JSONUtil.parse(data, CheckpointRecord.class);
        if (null == record) {
            return;
        }

        importShardOffsets(record.getShardOffsets());
        if (null != record.getQueueSnapshotMap()) {
            queueSnapshotMap.putAll(record.getQueueSnapshotMap());
        }
        indexSnapshot = record.getIndexSnapshot();
    }

    /**
     * JSON-friendly view for persistence: values in shard order,
     * [master, commit, dispatched]; long accumulators serialize
     * destructively (Jackson reads getThenReset as a property), so the
     * runtime shape must never hit the JSON mapper directly
     */
    public long[][] exportShardOffsets() {
        return new long[][] {
            toValues(masterOffsets),
            toValues(commitOffsets),
            toValues(dispatchedOffsets)
        };
    }

    public void importShardOffsets(long[][] values) {
        if (null == values || values.length != 3) {
            return;
        }

        importValues(masterOffsets, values[0]);
        importValues(commitOffsets, values[1]);
        importValues(dispatchedOffsets, values[2]);
    }

    private long[] toValues(LongAccumulator[] accumulators) {
        long[] values = new long[accumulators.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = accumulators[i].get();
        }
        return values;
    }

    private void importValues(LongAccumulator[] accumulators, long[] values) {
        if (null == values) {
            return;
        }

        int length = Math.min(values.length, accumulators.length);
        for (int i = 0; i < length; i++) {
            accumulators[i].reset();
            accumulators[i].accumulate(values[i]);
        }
    }

    private LongAccumulator[] newAccumulators() {
        LongAccumulator[] accumulators = new LongAccumulator[shardNumber];
        for (int i = 0; i < shardNumber; i++) {
            accumulators[i] = new LongAccumulator(Long::max, 0);
        }
        return accumulators;
    }
}
