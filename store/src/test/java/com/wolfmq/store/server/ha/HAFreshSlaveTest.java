package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import com.wolfmq.store.server.ha.support.Writer;
import java.nio.file.Path;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * the master already holds data in several files when a brand-new slave shows up.
 * The slave starts from the earliest offset the master still holds and becomes a full replica.
 *
 * <p>This also covers the "fresh slave never starts" gap: an empty commitLog has no file at all
 * (recovery doesn't create one, the master creates its first file lazily on the first write),
 * so the slave's very first frame has to create the file.
 */
class HAFreshSlaveTest {

    @TempDir
    Path tmpDir;

    @Test
    void freshSlaveSyncsEverythingTheMasterHolds() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "fresh", 3, 100, false);
        try {
            // the master is filled before the slave is started
            Random random = new Random(7);
            for (int i = 0; i < 90; i++) {
                int shardId = random.nextInt(3);
                cluster.writeRaw(shardId, Writer.randomBytes(1024 + random.nextInt(150 * 1024), random));
            }

            CommitLogStore masterStore = cluster.getMaster().getCommitLogStore();
            CommitLogStore slaveStore = cluster.getSlave().getCommitLogStore();
            for (int shardId = 0; shardId < 3; shardId++) {
                assertTrue(cluster.getMaster().shardFileCount(shardId) >= 2,
                    "shard " + shardId + " should span several files");
                // the fresh slave has nothing at all, not even a file
                assertEquals(0, cluster.getSlave().shardFileCount(shardId),
                    "an empty commitLog has no file");
                assertEquals(shardId, slaveStore.getMaxOffset(shardId), "encode(0, shardId)");
            }

            cluster.startSlave();

            assertTrue(cluster.awaitAllConnected(10_000), "the slave's shards did not connect");
            assertTrue(cluster.awaitCaughtUp(30_000), "the fresh slave did not catch up");

            for (int shardId = 0; shardId < 3; shardId++) {
                assertEquals(masterStore.getMaxOffset(shardId), slaveStore.getMaxOffset(shardId));
                assertEquals(masterStore.getMinOffset(shardId), slaveStore.getMinOffset(shardId),
                    "the slave holds everything the master holds");
                assertEquals(cluster.getMaster().shardFileCount(shardId), cluster.getSlave().shardFileCount(shardId));
            }

            cluster.stopAndFlush();
            StorageNode.assertAllShardsIdentical(cluster.getMaster(), cluster.getSlave());
        } finally {
            cluster.close();
        }
    }

    @Test
    void slaveWithoutAMasterHaAddressWaitsInsteadOfFailing() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "no-address", 1, 1, false);
        try {
            // the master's HA address is not known yet: the way a slave starts before the
            // registry told it where the master is
            cluster.getSlave().getStoreConfig().setHaAddress(null);
            cluster.startSlave();

            var client = cluster.getClients().getClient(0);
            // the client runs its loop and says what it is waiting for
            assertTrue(Await.until(() -> "NO_MASTER_HA_ADDRESS".equals(client.getLastReject()), 10_000),
                "the client must report why it doesn't connect: " + client.getLastReject());
            assertEquals(0, client.getHandshakeAttempts().get(),
                "no attempt is made without an address");
            assertEquals(0, cluster.getServer().getAcceptedCount());
            assertEquals(ConnectionState.READY, client.getConnectionState(), "it waits, it doesn't fail");

            // the address shows up: the slave connects by itself
            cluster.getSlave().getStoreConfig().setHaAddress("127.0.0.1:" + cluster.getServer().getPort());
            assertTrue(cluster.awaitAllConnected(10_000), "the slave must connect once it knows the address");
        } finally {
            cluster.close();
        }
    }
}
