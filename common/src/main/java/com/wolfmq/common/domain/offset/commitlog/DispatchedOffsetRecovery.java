package com.wolfmq.common.domain.offset.commitlog;

import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffsetManager;

/**
 * recalibrates the shard-level dispatched offsets after consume queue / index recovery:
 * the dispatch watermark can never run ahead of the slowest queue record
 * nor ahead of the shard-level commit offset
 */
public class DispatchedOffsetRecovery {
    private final QueueOffsetManager queueOffsetManager;
    private final QueueProgress queueProgress;

    public DispatchedOffsetRecovery(QueueOffsetManager queueOffsetManager, QueueProgress queueProgress) {
        this.queueOffsetManager = queueOffsetManager;
        this.queueProgress = queueProgress;
    }

    public void recoverDispatchedOffset() {
        Long[] queueMinimums = queueOffsetManager.getMinCommitOffsets();

        for (int shardId = 0; shardId < queueMinimums.length; shardId++) {
            Long minimum = queueMinimums[shardId];
            if (minimum == null) {
                continue;
            }

            long commitOffset = queueProgress.getCommitOffset(shardId);
            queueProgress.updateDispatchedOffset(shardId, Math.min(minimum, commitOffset));
        }
    }
}
