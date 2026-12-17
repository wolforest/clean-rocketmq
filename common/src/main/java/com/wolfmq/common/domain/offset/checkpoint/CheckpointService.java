package com.wolfmq.common.domain.offset.checkpoint;

import java.util.Map;

public interface CheckpointService {
    void updateCommitOffset(int shardId, long commitOffset);

    Long getCommitOffset(int shardId);

    void updateDispatchedOffset(int shardId, long commitOffset);

    Long getDispatchedOffset(int shardId);

    void updateMasterOffset(int shardId, long commitOffset);

    Long getMasterOffset(int shardId);

    void updateIndexedOffset(int shardId, long indexOffset);

    Long getIndexedOffset(int shardId);

    String getQueueSnapshot(String topic, int queueId);

    void saveQueueSnapshot(String topic, int queueId, String snapshot);

}
