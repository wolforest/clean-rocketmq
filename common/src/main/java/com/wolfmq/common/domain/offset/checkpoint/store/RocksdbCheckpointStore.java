package com.wolfmq.common.domain.offset.checkpoint.store;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.checkpoint.CheckpointService;
import lombok.Data;
import java.util.Map;

@Data
public class RocksdbCheckpointStore implements CheckpointService, CheckpointStore {
    private final MemoryCheckpointStore memoryStore;

    public RocksdbCheckpointStore(StoreConfig storeConfig) {
        this.memoryStore = new MemoryCheckpointStore(storeConfig);
    }

    @Override
    public void updateCommitOffset(int shardId, long commitOffset) {
        memoryStore.updateCommitOffset(shardId, commitOffset);
    }

    @Override
    public Long getCommitOffset(int shardId) {
        return memoryStore.getCommitOffset(shardId);
    }

    @Override
    public void updateDispatchedOffset(int shardId, long commitOffset) {
        memoryStore.updateDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public Long getDispatchedOffset(int shardId) {
        return memoryStore.getDispatchedOffset(shardId);
    }

    @Override
    public void resetDispatchedOffset(int shardId, long commitOffset) {
        memoryStore.resetDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public void updateMasterOffset(int shardId, long commitOffset) {
        memoryStore.updateMasterOffset(shardId, commitOffset);
    }

    @Override
    public Long getMasterOffset(int shardId) {
        return memoryStore.getMasterOffset(shardId);
    }

    @Override
    public String getQueueSnapshot(String topic, int queueId) {
        return memoryStore.getQueueSnapshot(topic, queueId);
    }

    @Override
    public void saveQueueSnapshot(String topic, int queueId, String snapshot) {
        memoryStore.saveQueueSnapshot(topic, queueId, snapshot);
    }

    @Override
    public String getIndexSnapshot() {
        return memoryStore.getIndexSnapshot();
    }

    @Override
    public void saveIndexSnapshot(String snapshot) {
        memoryStore.saveIndexSnapshot(snapshot);
    }

    @Override
    public long[] getMasterOffsets() {
        return memoryStore.getMasterOffsets();
    }

    @Override
    public long[] getCommitOffsets() {
        return memoryStore.getCommitOffsets();
    }

    @Override
    public long[] getDispatchedOffsets() {
        return memoryStore.getDispatchedOffsets();
    }

    @Override
    public Map<String, String> getQueueSnapshotMap() {
        return memoryStore.getQueueSnapshotMap();
    }

    @Override
    public void load() {

    }

    @Override
    public void save() {

    }
}
