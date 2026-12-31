package com.wolfmq.store.server.ha.server.replication;

import cn.coderule.common.arch.component.Lifecycle;
import cn.coderule.common.concurrent.thread.ServiceThread;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

/**
 * hook of the write path on the master, EnqueueService calls sync() once the message reached
 * the commitLog:
 * <ul>
 *   <li>wake the transfer threads of the message's shard, so the replication starts right away</li>
 *   <li>in SYNC mode (StoreConfig.syncReplication) write is answered only after a slave
 *       acknowledged it, like RocketMQ's SYNC_MASTER: with no slave connected it runs into
 *       slaveTimeout and answers FLUSH_SLAVE_TIMEOUT</li>
 * </ul>
 * With HA off, or on a slave, sync() is a pass-through.
 *
 * <p>the waiting is done by this service's thread: the thread which completes the local flush
 * (the group flusher) is never blocked. The checker starts with the first SYNC write and
 * polls only while writes are waiting.
 */
@Slf4j
public class ReplicationCoordinator extends ServiceThread implements Lifecycle {

    /**
     * how often the pending writes are checked against the slaves' acknowledgements
     */
    private static final long CHECK_INTERVAL_MS = 1;
    /**
     * how long the checker sleeps while no write waits for a slave: a new waiter wakes it up
     */
    private static final long IDLE_INTERVAL_MS = 1_000;

    private final StoreConfig storeConfig;
    /**
     * null when HA is off or the store is a slave
     */
    private final ShardRegistry shardRegistry;
    private final OffsetCodec codec;

    /**
     * writes waiting for a slave, guarded by itself
     */
    private final List<ReplicaWaiter> waiters = new ArrayList<>();
    private final AtomicBoolean startedOnce = new AtomicBoolean(false);
    /**
     * set by shutdown(). The thread's own stopped flag isn't enough: it is only set for a
     * thread that was started, and the checker starts with the first SYNC write
     */
    private final AtomicBoolean shutdownRequested = new AtomicBoolean(false);

    public ReplicationCoordinator(StoreConfig storeConfig) {
        this(storeConfig, null);
    }

    public ReplicationCoordinator(StoreConfig storeConfig, ShardRegistry shardRegistry) {
        this.storeConfig = storeConfig;
        this.shardRegistry = shardRegistry;
        this.codec = new OffsetCodec(storeConfig.getCommit().getMaxShardingNumber());

        this.setDaemon(true);
    }

    @Override
    public String getServiceName() {
        return ReplicationCoordinator.class.getSimpleName();
    }

    /**
     * @return the future the caller waits for: the local one, or one completed by the slave's ack
     */
    public CompletableFuture<EnqueueResult> sync(EnqueueFuture request) {
        CompletableFuture<EnqueueResult> future = request.getFuture();
        if (shouldSkip(request)) {
            return future;
        }

        if (future.isDone()) {
            return replicate(future.join());
        }

        // the message is still being flushed: go on where the flusher completes it
        return future.thenCompose(this::replicate);
    }

    private boolean shouldSkip(EnqueueFuture request) {
        return null == request.getFuture()
            || !storeConfig.isEnableHA()
            || null == shardRegistry
            || !request.isInsertSuccess();
    }

    /**
     * the message is stored locally: start its replication and, in SYNC mode, wait for a slave.
     * Never blocks: it may run on the group flusher's thread.
     */
    private CompletableFuture<EnqueueResult> replicate(EnqueueResult result) {
        if (!result.isSuccess() || null == result.getInsertResult()) {
            return CompletableFuture.completedFuture(result);
        }

        long commitOffset = result.getCommitOffset();
        long commitPosition = codec.decode(commitOffset);
        int shardId = codec.shardIdOf(commitOffset);

        // let the transfer threads know there is something new to send
        shardRegistry.wakeupTransfers(shardId);

        if (!storeConfig.isSyncReplication()) {
            return CompletableFuture.completedFuture(result);
        }

        // the encoded offset right behind the message: what a slave must have acknowledged.
        // InsertResult.wroteOffset is a position inside one file, it can't be compared with what slaves report
        long nextPosition = commitPosition + result.getInsertResult().getWroteBytes();
        long nextOffset = codec.encode(nextPosition, shardId);
        if (shardRegistry.isReplicated(shardId, nextOffset)) {
            return CompletableFuture.completedFuture(result);
        }

        return waitReplica(shardId, nextOffset, result);
    }

    private CompletableFuture<EnqueueResult> waitReplica(int shardId, long nextOffset, EnqueueResult result) {
        long deadline = System.currentTimeMillis() + storeConfig.getSlaveTimeout();
        ReplicaWaiter waiter = new ReplicaWaiter(shardId, nextOffset, result, deadline);

        synchronized (waiters) {
            if (shutdownRequested.get()) {
                EnqueueResult error = notReplicated(result, EnqueueStatus.SLAVE_NOT_AVAILABLE);
                return CompletableFuture.completedFuture(error);
            }
            waiters.add(waiter);
        }

        // the checker thread only runs while it is needed
        if (startedOnce.compareAndSet(false, true)) {
            startQuietly();
        }
        this.wakeup();

        return waiter.future;
    }

    @Override
    public void run() {
        log.info("{} service started", getServiceName());

        boolean waiting = false;
        while (!isStopped() && !shutdownRequested.get()) {
            await(waiting ? CHECK_INTERVAL_MS : IDLE_INTERVAL_MS);
            waiting = checkWaiters();
        }

        log.info("{} service ended", getServiceName());
    }

    private void startQuietly() {
        try {
            this.start();
        } catch (Exception e) {
            log.error("start {} failed", getServiceName(), e);
        }
    }

    /**
     * @return whether writes are still waiting for a slave
     */
    private boolean checkWaiters() {
        List<ReplicaWaiter> pending;
        synchronized (waiters) {
            if (waiters.isEmpty()) {
                return false;
            }
            pending = List.copyOf(waiters);
        }

        long now = System.currentTimeMillis();
        for (ReplicaWaiter waiter : pending) {
            EnqueueStatus status = null;
            if (shardRegistry.isReplicated(waiter.shardId, waiter.nextOffset)) {
                // acknowledged by a slave
            } else if (now >= waiter.deadline) {
                status = EnqueueStatus.FLUSH_SLAVE_TIMEOUT;
            } else {
                // still waiting for a slave
                continue;
            }

            removeWaiter(waiter);
            completeWaiter(waiter, status);
        }

        return isWaitersNotEmpty();
    }

    private void removeWaiter(ReplicaWaiter waiter) {
        synchronized (waiters) {
            waiters.remove(waiter);
        }
    }

    private boolean isWaitersNotEmpty() {
        synchronized (waiters) {
            return !waiters.isEmpty();
        }
    }

    private void completeWaiter(ReplicaWaiter waiter, EnqueueStatus status) {
        EnqueueResult result = null == status
            ? waiter.result
            : notReplicated(waiter.result, status);
        waiter.future.complete(result);
    }

    private static EnqueueResult notReplicated(EnqueueResult result, EnqueueStatus status) {
        EnqueueResult notReplicated = new EnqueueResult(status, result.getInsertResult());
        notReplicated.setStoreGroup(result.getStoreGroup());
        notReplicated.setMessageId(result.getMessageId());
        notReplicated.setTransactionId(result.getTransactionId());
        notReplicated.setRegion(result.getRegion());
        notReplicated.setCommitOffset(result.getCommitOffset());
        notReplicated.setQueueId(result.getQueueId());
        notReplicated.setQueueOffset(result.getQueueOffset());
        return notReplicated;
    }

    @Override
    public void shutdown() throws Exception {
        shutdownRequested.set(true);
        super.shutdown();

        // nobody waits for a store that goes down
        List<ReplicaWaiter> pending;
        synchronized (waiters) {
            pending = List.copyOf(waiters);
            waiters.clear();
        }

        for (ReplicaWaiter waiter : pending) {
            waiter.future.complete(
                notReplicated(waiter.result, EnqueueStatus.SLAVE_NOT_AVAILABLE)
            );
        }
    }
}
