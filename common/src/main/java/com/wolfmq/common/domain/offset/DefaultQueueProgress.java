package com.wolfmq.common.domain.offset;

import com.wolfmq.common.domain.offset.checkpoint.CheckpointFacade;
import com.wolfmq.common.domain.offset.checkpoint.store.CheckpointStore;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffsetManager;

public class DefaultQueueProgress extends CheckpointFacade implements QueueProgress {
    private final OffsetCodec offsetCodec;
    private final QueueOffsetManager queueOffsetManager;
    private boolean shutdownSuccessfully = false;

    public DefaultQueueProgress(
        CheckpointStore store,
        OffsetCodec offsetCodec,
        QueueOffsetManager queueOffsetManager
    ) {
        super(store);

        this.offsetCodec = offsetCodec;
        this.queueOffsetManager = queueOffsetManager;
    }

    @Override
    public boolean isShutdownSuccessfully() {
        return shutdownSuccessfully;
    }

    @Override
    public void setShutdownSuccessfully(boolean shutdownSuccessfully) {
        this.shutdownSuccessfully = shutdownSuccessfully;
    }

    @Override
    public void updateCommitOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        updateCommitOffset(shardId, commitOffset);
    }

    @Override
    public void updateDispatchedOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        updateDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public void updateIndexedOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        updateIndexedOffset(shardId, commitOffset);
    }

    @Override
    public boolean reachesQueueCommitOffset(String topic, int queueId, long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        return queueOffsetManager.reachesCommitOffset(topic, queueId, shardId, commitOffset);
    }

    @Override
    public void updateQueueCommitOffset(String topic, int queueId, long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        queueOffsetManager.updateCommitOffset(topic, queueId, shardId, commitOffset);
    }

    @Override
    public boolean reachesIndexedOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        Long oldOffset = getIndexedOffset(shardId);
        if (oldOffset == null) {
            return true;
        }

        return commitOffset >= oldOffset;
    }

    @Override
    public long getQueueOffset(String topic, int queueId) {
        return queueOffsetManager.getQueueOffset(topic, queueId);
    }

    @Override
    public void updateQueueOffset(String topic, int queueId, long queueOffset) {
        queueOffsetManager.updateQueueOffset(topic, queueId, queueOffset);
    }

    @Override
    public long assignQueueOffset(String topic, int queueId, int num) {
        return queueOffsetManager.assign(topic, queueId, num);
    }

    public String getQueueSnapshot(String topic, int queueId) {
        return queueOffsetManager.getSnapshot(topic, queueId);
    }

    @Override
    public void saveQueueSnapshot(String topic, int queueId, String snapshot) {
        queueOffsetManager.saveSnapshot(topic, queueId, snapshot);
    }

    @Override
    public void loadQueueSnapshot(String topic, int queueId) {
        queueOffsetManager.loadSnapshot(topic, queueId);
    }
}
