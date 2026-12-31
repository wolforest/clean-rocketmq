package com.wolfmq.store.server.ha.server.replication;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.InsertStatus;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class ReplicationCoordinatorTest {

    private StoreConfig storeConfig;
    private ShardRegistry shardRegistry;
    private ReplicationCoordinator synchronizer;

    @BeforeEach
    void setUp() {
        storeConfig = new StoreConfig();
        // the 7 replication-path tests below exercise the master behaviour, which the
        // shouldSkip guard only unlocks when HA is on
        storeConfig.setEnableHA(true);
        shardRegistry = mock(ShardRegistry.class);
        synchronizer = new ReplicationCoordinator(storeConfig, shardRegistry);
    }

    @Test
    void testGetServiceName() {
        assertEquals("ReplicationCoordinator", synchronizer.getServiceName());
    }

    /**
     * a stored message: shard 0, maxShardingNumber is the config's default
     */
    private static EnqueueFuture stored(long commitOffset, int wroteBytes) {
        InsertResult insertResult = InsertResult.builder()
            .status(InsertStatus.PUT_OK)
            .wroteOffset(0)
            .wroteBytes(wroteBytes)
            .build();
        MessageBO messageBO = mock(MessageBO.class);
        EnqueueResult result = EnqueueResult.success(insertResult, messageBO);
        result.setCommitOffset(commitOffset);
        return EnqueueFuture.builder()
            .insertResult(insertResult)
            .future(CompletableFuture.completedFuture(result))
            .build();
    }

    @Test
    void testSyncIsAPassThroughWhenThereIsNoHAServer() throws Exception {
        // HA off, or the store is a slave
        ReplicationCoordinator passThrough = new ReplicationCoordinator(storeConfig);
        EnqueueFuture enqueueFuture = stored(1000L, 100);

        CompletableFuture<EnqueueResult> result = passThrough.sync(enqueueFuture);

        assertSame(enqueueFuture.getFuture(), result, "the local future is handed back untouched");
    }

    @Test
    void testAsyncMasterWakesTheTransferOfTheShardAndDoesNotWait() throws Exception {
        storeConfig.setSyncReplication(false);
        EnqueueFuture enqueueFuture = stored(1000L, 100);

        CompletableFuture<EnqueueResult> result = synchronizer.sync(enqueueFuture);

        // the message is already stored and acknowledged: nothing is waited for
        assertTrue(result.isDone());
        assertEquals(EnqueueStatus.PUT_OK, result.get().getStatus());
        verify(shardRegistry).wakeupTransfers(0);
        verify(shardRegistry, never()).isReplicated(anyInt(), anyLong());
    }

    @Test
    void testSyncMasterWakesTheTransferOfTheMessagesShard() throws Exception {
        storeConfig.setSyncReplication(true);
        // an offset of shard 2 (offset % maxShardingNumber)
        long commitOffset = storeConfig.getCommit().getMaxShardingNumber() * 1000L + 2;

        CompletableFuture<EnqueueResult> result = synchronizer.sync(stored(commitOffset, 100));

        verify(shardRegistry).wakeupTransfers(2);
        assertFalse(result.isDone(), "nothing acknowledged the message yet");
    }

    @Test
    void testSyncMasterIsAnsweredOnceASlaveAcknowledgedTheMessage() throws Exception {
        storeConfig.setSyncReplication(true);
        long maxShardingNumber = storeConfig.getCommit().getMaxShardingNumber();
        long commitOffset = maxShardingNumber * 1000L;
        // a slave acknowledged everything up to right behind the message
        when(shardRegistry.isReplicated(eq(0), eq(maxShardingNumber * 1100L))).thenReturn(true);

        CompletableFuture<EnqueueResult> result = synchronizer.sync(stored(commitOffset, 100));

        assertEquals(EnqueueStatus.PUT_OK, result.get(10, TimeUnit.SECONDS).getStatus());
        // the target is the encoded offset behind the message, not the file-local wroteOffset
        verify(shardRegistry).isReplicated(0, maxShardingNumber * 1100L);
    }

    @Test
    void testSyncMasterTimesOutWithoutASlave() throws Exception {
        storeConfig.setSyncReplication(true);
        storeConfig.setSlaveTimeout(200);

        CompletableFuture<EnqueueResult> result = synchronizer.sync(stored(1000L, 100));

        // exactly like RocketMQ's SYNC_MASTER: no slave, no success
        assertEquals(EnqueueStatus.FLUSH_SLAVE_TIMEOUT, result.get(10, TimeUnit.SECONDS).getStatus());
    }

    @Test
    void testAFailedInsertIsNotReplicated() {
        storeConfig.setSyncReplication(true);

        CompletableFuture<EnqueueResult> result = synchronizer.sync(EnqueueFuture.failure());

        assertTrue(result.isDone());
        verifyNoInteractions(shardRegistry);
    }

    @Test
    void testAMessageThatIsStillBeingFlushedIsReplicatedOnceTheFlushIsDone() throws Exception {
        storeConfig.setSyncReplication(false);
        // the write path hands the future over before the group flusher completed it
        CompletableFuture<EnqueueResult> flushing = new CompletableFuture<>();
        InsertResult insertResult = InsertResult.builder()
            .status(InsertStatus.PUT_OK).wroteOffset(0).wroteBytes(100).build();
        EnqueueFuture enqueueFuture = EnqueueFuture.builder()
            .insertResult(insertResult).future(flushing).build();

        CompletableFuture<EnqueueResult> result = synchronizer.sync(enqueueFuture);

        assertFalse(result.isDone(), "the message is not stored yet");
        verify(shardRegistry, never()).wakeupTransfers(anyInt());

        EnqueueResult flushed = EnqueueResult.success(insertResult, mock(MessageBO.class));
        flushed.setCommitOffset(3000L);
        flushing.complete(flushed);

        assertEquals(EnqueueStatus.PUT_OK, result.get(10, TimeUnit.SECONDS).getStatus());
        verify(shardRegistry).wakeupTransfers(0);
    }

    @Test
    void testShutdownReleasesWhatWaitsForASlave() throws Exception {
        storeConfig.setSyncReplication(true);
        storeConfig.setSlaveTimeout(60_000);
        CompletableFuture<EnqueueResult> waiting = synchronizer.sync(stored(1000L, 100));

        synchronizer.shutdown();

        // nobody waits for a store that goes down
        assertEquals(EnqueueStatus.SLAVE_NOT_AVAILABLE, waiting.get(10, TimeUnit.SECONDS).getStatus());
    }

    @Test
    void testASyncMasterWriteAfterShutdownIsAnsweredAtOnce() throws Exception {
        storeConfig.setSyncReplication(true);
        // a long slaveTimeout: the answer must not come from running into it
        storeConfig.setSlaveTimeout(60_000);
        // the checker thread never started, no write waited before the shutdown
        synchronizer.shutdown();

        CompletableFuture<EnqueueResult> result = synchronizer.sync(stored(1000L, 100));

        assertEquals(EnqueueStatus.SLAVE_NOT_AVAILABLE, result.get(1, TimeUnit.SECONDS).getStatus(),
            "a write that arrives after the shutdown is not left waiting");
    }
}
