package com.wolfmq.store.domain.offset;

import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.offset.checkpoint.CheckpointFacade;
import com.wolfmq.store.domain.offset.checkpoint.store.CheckpointStore;
import com.wolfmq.store.domain.offset.commitlog.DispatchedOffsetRecovery;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.offset.consumequeue.QueueOffsetManager;
import com.wolfmq.store.domain.offset.index.IndexOffsetManager;

public class DefaultQueueProgress implements QueueProgress {
    private final CheckpointFacade checkpoint;
    private final OffsetCodec offsetCodec;
    private final QueueOffsetManager queueOffsetManager;
    private final IndexOffsetManager indexOffsetManager;
    private final DispatchedOffsetRecovery dispatchedOffsetRecovery;
    private volatile boolean shutdownSuccessfully = false;

    public DefaultQueueProgress(
        CheckpointStore store,
        OffsetCodec offsetCodec,
        QueueOffsetManager queueOffsetManager,
        IndexOffsetManager indexOffsetManager
    ) {
        this.checkpoint = new CheckpointFacade(store);
        this.offsetCodec = offsetCodec;
        this.queueOffsetManager = queueOffsetManager;
        this.indexOffsetManager = indexOffsetManager;

        this.dispatchedOffsetRecovery = new DispatchedOffsetRecovery(
            queueOffsetManager,
            this
        );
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
        checkpoint.updateCommitOffset(shardId, commitOffset);
    }

    @Override
    public Long getCommitOffset(int shardId) {
        return checkpoint.getCommitOffset(shardId);
    }

    @Override
    public void updateDispatchedOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        updateDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public void updateDispatchedOffset(int shardId, long commitOffset) {
        checkpoint.updateDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public Long getDispatchedOffset(int shardId) {
        return checkpoint.getDispatchedOffset(shardId);
    }

    @Override
    public void resetDispatchedOffset(int shardId, long commitOffset) {
        checkpoint.resetDispatchedOffset(shardId, commitOffset);
    }

    @Override
    public void recoverDispatchedOffset() {
        dispatchedOffsetRecovery.recoverDispatchedOffset();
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
    public long getQueueOffset(String topic, int queueId) {
        return queueOffsetManager.getQueueOffset(topic, queueId);
    }

    @Override
    public void updateQueueOffset(String topic, int queueId, long queueOffset) {
        queueOffsetManager.updateQueueOffset(topic, queueId, queueOffset);
    }

    @Override
    public long assignQueueOffset(String topic, int queueId) {
        return queueOffsetManager.assign(topic, queueId);
    }

    @Override
    public long advanceQueueOffset(String topic, int queueId, long offset) {
        return queueOffsetManager.advance(topic, queueId, offset);
    }

    @Override
    public String getQueueSnapshot(String topic, int queueId) {
        return queueOffsetManager.getSnapshot(topic, queueId);
    }

    @Override
    public void saveQueueSnapshot(String topic, int queueId, String snapshot) {
        queueOffsetManager.saveSnapshot(topic, queueId, snapshot);
    }

    @Override
    public boolean reachesIndexCommitOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        return indexOffsetManager.reachesCommitOffset(shardId, commitOffset);
    }

    @Override
    public void updateIndexCommitOffset(long commitOffset) {
        int shardId = offsetCodec.shardIdOf(commitOffset);
        indexOffsetManager.updateCommitOffset(shardId, commitOffset);
    }

    @Override
    public long getIndexOffset() {
        return indexOffsetManager.getIndexOffset();
    }

    @Override
    public void updateIndexOffset(long indexOffset) {
        indexOffsetManager.updateIndexOffset(indexOffset);
    }

    @Override
    public long assignIndexOffset() {
        return indexOffsetManager.assign();
    }

    @Override
    public long advanceIndexOffset(long offset) {
        return indexOffsetManager.advance(offset);
    }

    @Override
    public String getIndexSnapshot() {
        return indexOffsetManager.getSnapshot();
    }

    @Override
    public void saveIndexSnapshot(String snapshot) {
        indexOffsetManager.saveSnapshot(snapshot);
    }

}
