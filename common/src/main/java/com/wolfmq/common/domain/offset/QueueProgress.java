package com.wolfmq.common.domain.offset;

/**
 * @renamed from QueueOffsetService to QueueProgressService
 * @renamed from QueueProgressService to QueueProgress
 */
public interface QueueProgress {
    boolean isShutdownSuccessfully();
    void setShutdownSuccessfully(boolean shutdownSuccessfully);

    void updateCommitOffset(long commitOffset);
    Long getCommitOffset(int shardId);

    void updateDispatchedOffset(long commitOffset);
    void updateDispatchedOffset(int shardId, long commitOffset);
    Long getDispatchedOffset(int shardId);
    void resetDispatchedOffset(int shardId, long commitOffset);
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

    /**
     * the counter holds the index of the last written unit (inclusive), -1
     * when nothing was written
     */
    long getQueueOffset(String topic, int queueId);

    /** the checkpoint write-back: set the counter to the last written index */
    void updateQueueOffset(String topic, int queueId, long queueOffset);

    /**
     * read-only: the index the next unit will take (counter + 1), the counter
     * is advanced when the unit is written (advance)
     */
    long assignQueueOffset(String topic, int queueId);

    /**
     * the unit with this index is on disk: the counter moves to it, repeated
     * or replayed writes are idempotent
     */
    long advanceQueueOffset(String topic, int queueId, long offset);

    String getQueueSnapshot(String topic, int queueId);
    void saveQueueSnapshot(String topic, int queueId, String snapshot);

    boolean reachesIndexCommitOffset(long commitOffset);
    void updateIndexCommitOffset(long commitOffset);

    long getIndexOffset();
    void updateIndexOffset(long indexOffset);

    long assignIndexOffset();

    /**
     * the unit with this index is on disk: the counter moves to it, repeated
     * or replayed writes are idempotent
     */
    long advanceIndexOffset(long offset);

    String getIndexSnapshot();
    void saveIndexSnapshot(String snapshot);
}
