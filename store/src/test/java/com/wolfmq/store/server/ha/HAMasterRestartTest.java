package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.store.server.ha.server.DefaultHAServer;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import com.wolfmq.store.server.ha.server.service.HandshakeArbiter;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import com.wolfmq.store.server.ha.support.Writer;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The master restarts on its recovered files while the slave is behind.
 * The slave reconnects to the restarted master and catches up from the offset it reports.
 *
 * <p>the data of this test fits into one commitLog file on purpose. Recovery of a shard that
 * spans several files doesn't bring back the tail of the last file (neither from the checkpoint
 * nor by scanning: every file is loaded as full and nothing recalibrates the last one), which is
 * a defect of CommitLogRecovery independent of HA. One file keeps this test about the
 * restart of the replication, see HAMasterRecoveryOfSeveralFilesTest for the defect itself.
 */
class HAMasterRestartTest {

    /**
     * about 10340 bytes on disk in a 1MB file
     */
    private static final int BODY = 10 * 1024;
    private static final String NAME = "restart";

    @TempDir
    Path tmpDir;

    @Test
    void slaveCatchesUpFromARestartedMaster() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, NAME, 1, 1, true);
        DefaultHAServer restartedServer = null;
        StorageNode restarted = null;
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            // 40 messages: the first part of the file, the slave gets them
            Writer.writeMessages(cluster.getMaster(), 40, BODY);
            cluster.wakeupTransfers(0);
            assertTrue(cluster.awaitCaughtUp(30_000), "the slave did not catch up");

            // the slave loses the master and the master keeps writing, still in the same file
            cluster.getSlave().getStoreConfig().setHaAddress("127.0.0.1:1");
            cluster.getClients().getClient(0).disconnect();
            assertTrue(
                Await.until(() -> cluster.getShardRegistry().getShard(0).getConnectionCount() == 0, 5_000),
                "the master must notice the broken connection");
            Writer.writeMessages(cluster.getMaster(), 30, BODY);

            long maxBefore = cluster.getMaster().getCommitLogStore().getMaxOffset(0);
            assertEquals(1, cluster.getMaster().shardFileCount(0), "the test relies on a single file");
            long slaveMaxBefore = cluster.getSlave().getCommitLogStore().getMaxOffset(0);
            assertTrue(slaveMaxBefore < maxBefore, "the slave must be behind");

            // the master goes down and comes back on the same files
            cluster.getServer().shutdown();
            cluster.getMaster().flushAndStopServices();
            restarted = StorageNode.create(tmpDir, NAME + "-master", 1, 1);
            restarted.getStoreConfig().setHaPort(NetworkUtil.getUsableLocalPort());
            ShardRegistry restartedRegistry = HaCluster.newRegistry(restarted.getStoreConfig());
            HandshakeArbiter restartedHandshakeArbiter = new HandshakeArbiter(
                restartedRegistry, restarted.getCommitLogStore());
            restartedServer = HaCluster.newServer(
                restarted.getStoreConfig(), restarted.getCommitLogStore(), restartedRegistry, restartedHandshakeArbiter);
            restartedServer.start();

            assertEquals(maxBefore, restarted.getCommitLogStore().getMaxOffset(0),
                "recovery must bring back the max offset");

            // the slave is told where the master listens now
            cluster.getSlave().getStoreConfig().setHaAddress("127.0.0.1:" + restartedServer.getPort());
            assertTrue(
                Await.until(() -> cluster.getClients().getClient(0).getConnectedCount().get() == 2, 30_000),
                "the slave must reconnect to the restarted master");
            assertTrue(awaitCaughtUp(restarted, cluster, 30_000), "the slave did not catch up");

            // and the restarted master keeps replicating new writes
            Writer.writeMessages(restarted, 30, BODY);
            restartedRegistry.wakeupTransfers(0);
            assertTrue(awaitCaughtUp(restarted, cluster, 30_000), "the slave did not catch up the new writes");

            assertEquals(1, restartedServer.getAcceptedCount());
            assertEquals(1, restartedRegistry.getShard(0).getConnectionCount());
            assertEquals(0, HAServerHandshakeTest.rejectedHandshakes(restartedHandshakeArbiter));

            cluster.stopAndFlush();
            restarted.flushAndStopServices();
            StorageNode.assertShardFilesIdentical(restarted, cluster.getSlave(), 0);
        } finally {
            if (null != restartedServer) {
                restartedServer.shutdown();
            }
            if (null != restarted) {
                restarted.flushAndStopServices();
            }
            cluster.close();
        }
    }

    private static boolean awaitCaughtUp(StorageNode master, HaCluster cluster, long timeoutMs)
        throws InterruptedException {
        return Await.until(
            () -> master.getCommitLogStore().getMaxOffset(0) == cluster.getSlave().getCommitLogStore().getMaxOffset(0)
                && master.getCommitLogStore().getMaxOffset(0) > 0,
            timeoutMs
        );
    }
}
