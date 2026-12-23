package com.wolfmq.common.domain.offset.checkpoint;

import com.wolfmq.common.domain.offset.CheckpointService;
import com.wolfmq.common.domain.offset.checkpoint.store.CheckpointStore;
import java.util.Map;

/**
 * @renamed from Checkpoint to CheckpointFacade
 */
public class CheckpointFacade implements CheckpointService {
    private final CheckpointStore store;

    public CheckpointFacade(CheckpointStore store) {
        this.store = store;
    }

    @Override
    public void updateCommitOffset(int shardId, long commitOffset) {
        store.updateCommitOffset(shardId, commitOffset);
    }

    @Override
    public Long getCommitOffset(int shardId) {
        return store.getCommitOffset(shardId);
    }

    @Override
    public void updateDispatchedOffset(int shardId, long commitOffset) {
        store.updateDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public Long getDispatchedOffset(int shardId) {
        return store.getDispatchedOffset(shardId);
    }

    @Override
    public void resetDispatchedOffset(int shardId, long commitOffset) {
        store.resetDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public void updateMasterOffset(int shardId, long commitOffset) {
        store.updateMasterOffset(shardId, commitOffset);
    }

    @Override
    public Long getMasterOffset(int shardId) {
        return store.getMasterOffset(shardId);
    }

    @Override
    public String getQueueSnapshot(String topic, int queueId) {
        return store.getQueueSnapshot(topic, queueId);
    }

    @Override
    public void saveQueueSnapshot(String topic, int queueId, String snapshot) {
        store.saveQueueSnapshot(topic, queueId, snapshot);
    }

    @Override
    public String getIndexSnapshot() {
        return store.getIndexSnapshot();
    }

    @Override
    public void saveIndexSnapshot(String snapshot) {
        store.saveIndexSnapshot(snapshot);
    }

    @Override
    public long[] getMasterOffsets() {
        return store.getMasterOffsets();
    }

    @Override
    public long[] getCommitOffsets() {
        return store.getCommitOffsets();
    }

    @Override
    public long[] getDispatchedOffsets() {
        return store.getDispatchedOffsets();
    }

    @Override
    public Map<String, String> getQueueSnapshotMap() {
        return store.getQueueSnapshotMap();
    }
}
