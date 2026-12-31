package com.wolfmq.store.server.ha.server.replication;

import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import java.util.concurrent.CompletableFuture;

/**
 * one SYNC write waiting for a slave to acknowledge it: the shard position to reach, the
 * result to complete when it does (or runs into the deadline), and the caller's future.
 * Package-private: it is ReplicationCoordinator's own bookkeeping.
 */
final class ReplicaWaiter {

    final int shardId;
    final long nextOffset;
    final EnqueueResult result;
    final long deadline;
    final CompletableFuture<EnqueueResult> future = new CompletableFuture<>();

    ReplicaWaiter(int shardId, long nextOffset, EnqueueResult result, long deadline) {
        this.shardId = shardId;
        this.nextOffset = nextOffset;
        this.result = result;
        this.deadline = deadline;
    }
}
