package com.wolfmq.common.domain.offset.checkpoint;

import java.util.Map;

public interface CheckpointService {
    void updateCommitOffset(int shardId, long commitOffset);
    Long getCommitOffset(int shardId);

    void updateDispatchedOffset(int shardId, long commitOffset);
    Long getDispatchedOffset(int shardId);
    void resetDispatchedOffset(int shardId, long commitOffset);

    void updateMasterOffset(int shardId, long commitOffset);
    Long getMasterOffset(int shardId);

    long[] getMasterOffsets();
    long[] getCommitOffsets();
    long[] getDispatchedOffsets();
    Map<String, String> getQueueSnapshotMap();

    String getQueueSnapshot(String topic, int queueId);
    void saveQueueSnapshot(String topic, int queueId, String snapshot);

    String getIndexSnapshot();
    void saveIndexSnapshot(String snapshot);


}
