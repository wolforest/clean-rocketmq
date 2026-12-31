package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * one shard, the data crosses several files: a full file ends with its end-of-file marker and
 * the data goes on in the next one. The slave has to reproduce the same layout, file by file.
 */
class HAReplicationAcrossFilesTest {

    /**
     * 17 blocks fill 1,044,480 of the 1,048,576 bytes of a file, the rest is the end-of-file marker
     */
    private static final int BLOCK_SIZE = 60 * 1024;

    @TempDir
    Path tmpDir;

    @Test
    void replicatesAcrossFileRolls() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "single", 1, 1, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            int blocks = 100;
            byte[] block = new byte[BLOCK_SIZE];
            for (int i = 0; i < blocks; i++) {
                Arrays.fill(block, (byte) i);
                cluster.writeRawAndNotify(0, block);
            }

            assertTrue(cluster.awaitCaughtUp(30_000), () -> "slave did not catch up: master="
                + cluster.getMaster().getCommitLogStore().getMaxOffset(0)
                + ", slave=" + cluster.getSlave().getCommitLogStore().getMaxOffset(0));

            CommitLogStore masterStore = cluster.getMaster().getCommitLogStore();
            CommitLogStore slaveStore = cluster.getSlave().getCommitLogStore();
            assertEquals(masterStore.getMaxOffset(0), slaveStore.getMaxOffset(0));
            // data keeps its file layout: a full file takes 1MB including its end-of-file marker
            int blocksPerFile = StorageNode.FILE_SIZE / BLOCK_SIZE;
            long expectedMax = (blocks / blocksPerFile) * (long) StorageNode.FILE_SIZE
                + (blocks % blocksPerFile) * (long) BLOCK_SIZE;
            assertEquals(expectedMax, masterStore.getMaxOffset(0),
                "a full file counts as written up to its end");

            int files = cluster.getMaster().shardFileCount(0);
            assertTrue(files >= 6, "several files expected, got " + files);
            assertEquals(files, cluster.getSlave().shardFileCount(0));

            // the connection survived every file roll: no disconnect, no reconnect
            assertEquals(1, cluster.getServer().getAcceptedCount());
            assertEquals(1, cluster.getShardRegistry().getShard(0).getConnectionCount());
            assertEquals(1, cluster.getClients().getClient(0).getConnectedCount().get());
            assertEquals(ConnectionState.TRANSFER, cluster.getClients().getClient(0).getConnectionState());
            assertEquals(0, HAServerHandshakeTest.rejectedHandshakes(cluster.getHandshakeArbiter()));

            cluster.stopAndFlush();
            StorageNode.assertShardFilesIdentical(cluster.getMaster(), cluster.getSlave(), 0);
        } finally {
            cluster.close();
        }
    }

    @Test
    void replicatesWithoutTheWritePathHook() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "no-hook", 1, 1, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            // nobody calls wakeupTransfers(): the transfer thread only has its idle poll
            byte[] block = new byte[BLOCK_SIZE];
            for (int i = 0; i < 40; i++) {
                Arrays.fill(block, (byte) i);
                cluster.writeRaw(0, block);
            }

            assertTrue(cluster.awaitCaughtUp(15_000), "the slave should catch up by polling alone");

            cluster.stopAndFlush();
            StorageNode.assertShardFilesIdentical(cluster.getMaster(), cluster.getSlave(), 0);
        } finally {
            cluster.close();
        }
    }
}
