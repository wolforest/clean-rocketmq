package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * the connection drops, the master keeps writing, the slave reconnects by itself
 * and catches up from the offset it reports in the handshake.
 */
class HAReconnectTest {

    /**
     * 17 blocks fill 1,044,480 of the 1,048,576 bytes of a file, the rest is the end-of-file marker
     */
    private static final int BLOCK = 60 * 1024;

    /**
     * nothing listens here: while the slave is pointed at it, it can't reconnect
     */
    private static final String DEAD_ADDRESS = "127.0.0.1:1";

    @TempDir
    Path tmpDir;

    @Test
    void slaveReconnectsAndCatchesUpWithWhatItMissed() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "reconnect", 1, 1, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            byte[] block = new byte[BLOCK];
            for (int i = 0; i < 30; i++) {
                Arrays.fill(block, (byte) i);
                cluster.writeRawAndNotify(0, block);
            }
            assertTrue(cluster.awaitCaughtUp(30_000), "the slave did not catch up");

            var masterStore = cluster.getMaster().getCommitLogStore();
            var slaveStore = cluster.getSlave().getCommitLogStore();
            var client = cluster.getClients().getClient(0);
            long slaveMaxBefore = slaveStore.getMaxOffset(0);

            // the connection drops, and the master can't be reached for a while
            String masterAddress = "127.0.0.1:" + cluster.getServer().getPort();
            cluster.getSlave().getStoreConfig().setHaAddress(DEAD_ADDRESS);
            client.disconnect();
            assertTrue(
                Await.until(() -> cluster.getShardRegistry().getShard(0).getConnectionCount() == 0, 5_000),
                "the master must notice the broken connection");
            assertEquals(1, cluster.getServer().getAcceptedCount());

            // the master keeps writing while the slave is away: two more files
            for (int i = 30; i < 70; i++) {
                Arrays.fill(block, (byte) i);
                cluster.writeRawAndNotify(0, block);
            }
            assertEquals(slaveMaxBefore, slaveStore.getMaxOffset(0),
                "nothing can reach the slave without a connection");

            // the master is reachable again: the slave reconnects by itself and catches up
            cluster.getSlave().getStoreConfig().setHaAddress(masterAddress);
            assertTrue(Await.until(() -> client.getConnectedCount().get() == 2, 30_000),
                "the slave must reconnect");
            assertTrue(cluster.awaitCaughtUp(30_000), "the slave did not catch up after reconnecting");

            assertEquals(masterStore.getMaxOffset(0), slaveStore.getMaxOffset(0));
            assertEquals(2, cluster.getServer().getAcceptedCount());
            assertEquals(1, cluster.getShardRegistry().getShard(0).getConnectionCount());
            assertEquals(2, client.getConnectedCount().get());
            assertEquals(ConnectionState.TRANSFER, client.getConnectionState());
            assertEquals(2, cluster.getHandshakeArbiter().getCount(HandshakeStatus.OK));
            assertEquals(0, HAServerHandshakeTest.rejectedHandshakes(cluster.getHandshakeArbiter()));

            // 40 blocks were written while the slave was away: two more files
            assertTrue(cluster.getMaster().shardFileCount(0) >= 3, "the master kept rolling files");

            cluster.stopAndFlush();
            StorageNode.assertShardFilesIdentical(cluster.getMaster(), cluster.getSlave(), 0);
        } finally {
            cluster.close();
        }
    }

    @Test
    void slaveResumesFromAMidBlockOffsetWhenDroppedDuringATransfer() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "mid-transfer", 1, 1, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            var masterStore = cluster.getMaster().getCommitLogStore();
            var slaveStore = cluster.getSlave().getCommitLogStore();
            var client = cluster.getClients().getClient(0);

            // throttle the master to 2MB a second: the 6MB transfer takes about 3 seconds,
            // so the connection can be dropped while it is still in progress
            cluster.getMaster().getStoreConfig().setMaxHaTransferBytesPerSecond(2L * 1024 * 1024);
            cluster.getMaster().getStoreConfig().setEnableHaFlowControl(true);

            byte[] block = new byte[BLOCK];
            for (int i = 0; i < 100; i++) {
                Arrays.fill(block, (byte) i);
                cluster.writeRawAndNotify(0, block);
            }
            long masterMax = masterStore.getMaxOffset(0);
            assertTrue(
                Await.until(() -> slaveStore.getMaxOffset(0) >= StorageNode.FILE_SIZE, 30_000),
                "the transfer should be in progress");
            long slaveMaxWhenDropped = slaveStore.getMaxOffset(0);
            assertTrue(slaveMaxWhenDropped < masterMax, "the transfer must still be in progress");

            String masterAddress = "127.0.0.1:" + cluster.getServer().getPort();
            cluster.getSlave().getStoreConfig().setHaAddress(DEAD_ADDRESS);
            client.disconnect();
            assertTrue(
                Await.until(() -> cluster.getShardRegistry().getShard(0).getConnectionCount() == 0, 5_000),
                "the master must notice the broken connection");
            long slaveMaxAfterDrop = slaveStore.getMaxOffset(0);
            assertTrue(slaveMaxAfterDrop >= slaveMaxWhenDropped && slaveMaxAfterDrop < masterMax,
                "only what was completely received before the drop is kept: " + slaveMaxAfterDrop);

            // a half frame received before the drop must not corrupt what comes after it:
            // the slave resumes from the offset it reports in the new handshake. Flow control is
            // measured per connection, the new connection starts with a full budget
            cluster.getSlave().getStoreConfig().setHaAddress(masterAddress);
            assertTrue(Await.until(() -> client.getConnectedCount().get() == 2, 30_000),
                "the slave must reconnect");
            assertTrue(cluster.awaitCaughtUp(60_000), "the slave did not catch up after reconnecting");

            assertEquals(masterStore.getMaxOffset(0), slaveStore.getMaxOffset(0));
            assertEquals(2, cluster.getServer().getAcceptedCount());
            assertEquals(2, client.getConnectedCount().get());
            assertEquals(0, HAServerHandshakeTest.rejectedHandshakes(cluster.getHandshakeArbiter()));

            cluster.stopAndFlush();
            StorageNode.assertShardFilesIdentical(cluster.getMaster(), cluster.getSlave(), 0);
        } finally {
            cluster.close();
        }
    }
}
