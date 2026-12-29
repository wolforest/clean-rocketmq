package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import com.wolfmq.store.server.ha.support.Writer;
import java.nio.file.Path;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * several shards with the real offset encoding (maxShardingNumber = 100),
 * random writes land in random shards while the slave is online. Every shard travels on
 * its own connection and ends up at its own encoded max offset.
 */
class HAMultiShardReplicationTest {

    private static final int SHARDS = 3;
    private static final int MAX_SHARDING_NUMBER = 100;

    @TempDir
    Path tmpDir;

    @Test
    void everyShardIsReplicatedOnItsOwnConnection() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "multi", SHARDS, MAX_SHARDING_NUMBER, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave's shards did not connect");

            // blocks up to 200KB: bigger than one 32KB transfer frame, and they don't fit
            // evenly into 1MB files, so every shard gets file rolls
            Random random = new Random(42);
            int writes = 150;
            for (int i = 0; i < writes; i++) {
                int shardId = random.nextInt(SHARDS);
                cluster.writeRawAndNotify(shardId, Writer.randomBytes(1024 + random.nextInt(200 * 1024), random));
            }

            assertTrue(cluster.awaitCaughtUp(30_000), "the slave did not catch up");

            CommitLogStore masterStore = cluster.getMaster().getCommitLogStore();
            CommitLogStore slaveStore = cluster.getSlave().getCommitLogStore();

            for (int shardId = 0; shardId < SHARDS; shardId++) {
                long masterMax = masterStore.getMaxOffset(shardId);
                long slaveMax = slaveStore.getMaxOffset(shardId);

                assertEquals(masterMax, slaveMax, "max offset of shard " + shardId);
                assertEquals(shardId, cluster.getMaster().getCodec().shardIdOf(masterMax),
                    "the master's offset of shard " + shardId + " must encode that shard");
                assertEquals(shardId, cluster.getSlave().getCodec().shardIdOf(slaveMax),
                    "the slave's offset of shard " + shardId + " must encode that shard");
                assertTrue(cluster.getMaster().getCodec().decode(masterMax) > StorageNode.FILE_SIZE,
                    "shard " + shardId + " should have crossed a file");
                assertEquals(masterStore.getMinOffset(shardId), slaveStore.getMinOffset(shardId));
            }

            // one connection per shard, none was lost on the way
            assertEquals(SHARDS, cluster.getServer().getAcceptedCount());
            assertEquals(SHARDS, cluster.getClients().connectedCount());
            for (int shardId = 0; shardId < SHARDS; shardId++) {
                assertEquals(1, cluster.getShardRegistry().getShard(shardId).getConnectionCount());
            }
            assertEquals(SHARDS, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
            assertEquals(0, HAServerHandshakeTest.rejectedHandshakes(cluster.getServer()));

            cluster.stopAndFlush();
            StorageNode.assertAllShardsIdentical(cluster.getMaster(), cluster.getSlave());
        } finally {
            cluster.close();
        }
    }
}
