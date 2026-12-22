package com.wolfmq.common.domain.offset;

import com.wolfmq.common.domain.offset.checkpoint.CheckpointService;

/**
 * @renamed from QueueOffsetService to QueueProgressService
 * @renamed from QueueProgressService to QueueProgress
 */
public interface QueueProgress extends CheckpointService {
    boolean isShutdownSuccessfully();
    void setShutdownSuccessfully(boolean shutdownSuccessfully);

    void updateCommitOffset(long commitOffset);
    void updateDispatchedOffset(long commitOffset);
    void recoverDispatchedOffset();

    /**
     * Compares the given queueCommitOffset with the queue commit offset in the checkpoint.
     *
     * @return true if the given offset is greater than
     *              or equal to the checkpoint offset
     *              or the checkpoint offset is null;
     *         false otherwise.
     */
    boolean reachesQueueCommitOffset(String topic, int queueId, long commitOffset);
    void updateQueueCommitOffset(String topic, int queueId, long commitOffset);

    long getQueueOffset(String topic, int queueId);
    void updateQueueOffset(String topic, int queueId, long queueOffset);

    /**
     * read the counter without advancing it: the offset of the next unit is
     * handed out here, the counter is advanced when the unit is written
     */
    long assignQueueOffset(String topic, int queueId, int num);
    default long assignQueueOffset(String topic, int queueId) {
        return assignQueueOffset(topic, queueId, 1);
    }

    /**
     * advance the counter to behind the written unit: the counter keeps the
     * max of what was written, replayed or repeated writes are idempotent
     */
    long advanceQueueOffset(String topic, int queueId, long offset);

    String getQueueSnapshot(String topic, int queueId);
    void saveQueueSnapshot(String topic, int queueId, String snapshot);

    boolean reachesIndexCommitOffset(long commitOffset);
    void updateIndexCommitOffset(long commitOffset);

    long getIndexOffset();
    void updateIndexOffset(long indexOffset);

    long assignIndexOffset(int num);
    default long assignIndexOffset() {
        return assignIndexOffset(1);
    }

    String getIndexSnapshot();
    void saveIndexSnapshot(String snapshot);


}
