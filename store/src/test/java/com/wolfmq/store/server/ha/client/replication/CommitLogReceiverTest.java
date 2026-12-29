package com.wolfmq.store.server.ha.client.replication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.store.server.ha.support.HaCluster;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * the one decision of the slave's receive path, CommitLogReceiver.appendCommitLog():
 * a frame the shard can't take ends the connection, so that the shard is resynchronised
 * from a handshake instead of being filled with something the master never held.
 */
class CommitLogReceiverTest {

    @TempDir
    Path tmpDir;

    @Test
    void aFrameTheShardCantTakeEndsTheConnection() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "bad-frame", 1, 1, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");
            cluster.writeRawAndNotify(0, new byte[] {1, 2, 3});
            assertTrue(cluster.awaitCaughtUp(10_000), "the slave did not catch up");
            long maxOffset = cluster.getSlave().getCommitLogStore().getMaxOffset(0);
            assertEquals(3L, maxOffset);

            CommitLogReceiver receiver = cluster.getClients().getClient(0).getReceiver();

            // the store throws on an offset that isn't a valid encoded offset
            assertFalse(receiver.appendCommitLog(-8L, 0, 64), "an offset the store refuses ends the connection");

            // a frame behind what the shard already holds is data the master has moved past
            assertFalse(receiver.appendCommitLog(0L, 0, 64), "a frame behind the max offset ends the connection");

            // a frame that is not right behind the data: the store refuses it
            assertFalse(receiver.appendCommitLog(2L * 1024 * 1024, 0, 64), "a frame with a gap ends the connection");

            // nothing of it reached the shard
            assertEquals(maxOffset, cluster.getSlave().getCommitLogStore().getMaxOffset(0));
        } finally {
            cluster.close();
        }
    }
}
