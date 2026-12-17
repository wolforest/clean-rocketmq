package com.wolfmq.common.domain.offset.checkpoint.store;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.checkpoint.CheckpointService;
import lombok.Data;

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
    public void updateMasterOffset(int shardId, long commitOffset) {
        memoryStore.updateMasterOffset(shardId, commitOffset);
    }

    @Override
    public Long getMasterOffset(int shardId) {
        return memoryStore.getMasterOffset(shardId);
    }

    @Override
    public void updateIndexedOffset(int shardId, long indexOffset) {
        memoryStore.updateIndexedOffset(shardId, indexOffset);
    }

    @Override
    public Long getIndexedOffset(int shardId) {
        return memoryStore.getIndexedOffset(shardId);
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
    public void load() {

    }

    @Override
    public void save() {

    }
}
