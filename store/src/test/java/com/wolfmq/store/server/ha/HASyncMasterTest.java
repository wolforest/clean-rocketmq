package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.store.server.ha.server.replication.ReplicationCoordinator;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import com.wolfmq.store.server.ha.support.Writer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SYNC / ASYNC semantics through the write path's hook, ReplicationCoordinator.sync(),
 * with real encoded messages: what a write waits for is what the slave really holds.
 */
class HASyncMasterTest {

    private static final int SHARDS = 3;
    private static final int MAX_SHARDING_NUMBER = 100;
    private static final int BODY = 10 * 1024;

    @TempDir
    Path tmpDir;

    @Test
    void syncWriteReturnsOkOnlyAfterTheSlaveAcknowledged() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "sync", 1, 1, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            StorageNode master = cluster.getMaster();
            master.getStoreConfig().setSyncReplication(true);
            ReplicationCoordinator synchronizer = new ReplicationCoordinator(
                master.getStoreConfig(), cluster.getShardRegistry());
            try {
                // 10KB messages don't fill a 1MB file exactly: 150 of them cross file boundaries
                int count = 150;
                for (int i = 0; i < count; i++) {
                    MessageBO messageBO = MessageMock.createMessage("HA_SYNC", BODY, 0, i);
                    EnqueueResult result = write(synchronizer, master, messageBO);

                    assertEquals(EnqueueStatus.PUT_OK, result.getStatus(), "message " + i);
                    // what the write waited for is what the slave already holds
                    assertTrue(cluster.getSlave().getCommitLogStore()
                            .getMaxOffset(messageBO.getCommitShard()) >= nextOffset(master, result, messageBO),
                        "slave behind message " + i);
                }

                assertTrue(cluster.getMaster().shardFileCount(0) >= 2, "the writes should cross a file");
                assertTrue(cluster.awaitCaughtUp(10_000));
            } finally {
                synchronizer.shutdown();
            }

            cluster.stopAndFlush();
            StorageNode.assertShardFilesIdentical(cluster.getMaster(), cluster.getSlave(), 0);
        } finally {
            cluster.close();
        }
    }

    @Test
    void syncWriteTimesOutWhenNoSlaveIsConnected() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "sync-timeout", 1, 1, false);
        try {
            // exactly like RocketMQ's SYNC_MASTER: no slave, no success
            StorageNode master = cluster.getMaster();
            master.getStoreConfig().setSyncReplication(true);
            master.getStoreConfig().setSlaveTimeout(300);
            ReplicationCoordinator synchronizer = new ReplicationCoordinator(
                master.getStoreConfig(), cluster.getShardRegistry());
            try {
                // what the write path does: store the message, then hand the future to the hook
                for (int i = 0; i < 3; i++) {
                    MessageBO messageBO = MessageMock.createMessage("HA_SYNC", 1024, 0, i);
                    EnqueueFuture stored = master.getFacade().insert(messageBO);
                    assertTrue(stored.get().isSuccess(), "the message is stored locally");

                    long begin = System.currentTimeMillis();
                    EnqueueResult result = synchronizer.sync(stored).get(10, TimeUnit.SECONDS);
                    long waited = System.currentTimeMillis() - begin;

                    assertEquals(EnqueueStatus.FLUSH_SLAVE_TIMEOUT, result.getStatus());
                    assertTrue(waited >= 250, "the write must wait for slaveTimeout, waited " + waited + "ms");
                }

                // the data is still the master's: written locally, just not replicated
                assertTrue(master.getCommitLogStore().getMaxOffset(0) > 0);
            } finally {
                synchronizer.shutdown();
            }
        } finally {
            cluster.close();
        }
    }

    @Test
    void asyncWriteNeverWaits() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "async", 1, 1, false);
        try {
            StorageNode master = cluster.getMaster();
            ReplicationCoordinator synchronizer = new ReplicationCoordinator(
                master.getStoreConfig(), cluster.getShardRegistry());
            try {
                List<MessageBO> messages = Writer.writeMessages(master, 20, 1024);
                for (MessageBO messageBO : messages) {
                    // the messages are stored already, the hook only wakes the transfer threads
                    long begin = System.currentTimeMillis();
                    EnqueueResult result = write(synchronizer, master, messageBO);
                    assertEquals(EnqueueStatus.PUT_OK, result.getStatus());
                    assertTrue(System.currentTimeMillis() - begin < 50, "ASYNC must not wait");
                }
            } finally {
                synchronizer.shutdown();
            }
        } finally {
            cluster.close();
        }
    }

    @Test
    void nextOffsetMatchesWhatTheSlaveReports() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "sync-offset", SHARDS, MAX_SHARDING_NUMBER, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");
            StorageNode master = cluster.getMaster();
            ReplicationCoordinator synchronizer = new ReplicationCoordinator(
                master.getStoreConfig(), cluster.getShardRegistry());
            try {
                // real messages land on random shards; the last one written to every shard
                // must end exactly at the offset the slave reports for that shard
                Map<Integer, EnqueueResult> lastOfShard = new ConcurrentHashMap<>();
                Map<Integer, MessageBO> lastMessageOfShard = new ConcurrentHashMap<>();
                int written = 0;
                while (lastOfShard.size() < SHARDS && written < 300) {
                    MessageBO messageBO = MessageMock.createMessage("HA_OFFSET", BODY, 0, written);
                    written++;
                    EnqueueResult result = write(synchronizer, master, messageBO);
                    if (!result.isSuccess()) {
                        continue;
                    }
                    lastOfShard.put(messageBO.getCommitShard(), result);
                    lastMessageOfShard.put(messageBO.getCommitShard(), messageBO);
                }

                assertEquals(SHARDS, lastOfShard.size(), "every shard should have got a message");
                assertTrue(cluster.awaitCaughtUp(30_000), "the slave did not catch up");

                for (int shardId = 0; shardId < SHARDS; shardId++) {
                    long expected = nextOffset(master, lastOfShard.get(shardId), lastMessageOfShard.get(shardId));
                    assertEquals(expected, master.getCommitLogStore().getMaxOffset(shardId),
                        "nextOffset of the last message must be the max offset of shard " + shardId);
                    assertEquals(expected, cluster.getSlave().getCommitLogStore().getMaxOffset(shardId),
                        "the slave must report the same offset for shard " + shardId);
                }
            } finally {
                synchronizer.shutdown();
            }
        } finally {
            cluster.close();
        }
    }

    /**
     * the write path: store the message, then hand the future to the hook
     */
    private static EnqueueResult write(ReplicationCoordinator synchronizer, StorageNode master, MessageBO messageBO)
        throws Exception {
        EnqueueFuture stored = master.getFacade().insert(messageBO);
        CompletableFuture<EnqueueResult> synced = synchronizer.sync(stored);
        return synced.get(10, TimeUnit.SECONDS);
    }

    /**
     * the encoded offset right behind the message, what a slave must acknowledge. The message's
     * length lives in the insert result: the encoder no longer writes it back to the MessageBO
     */
    private static long nextOffset(StorageNode master, EnqueueResult result, MessageBO messageBO) {
        var codec = master.getCodec();
        return codec.encode(
            codec.decode(result.getCommitOffset()) + result.getInsertResult().getWroteBytes(),
            messageBO.getCommitShard());
    }
}
