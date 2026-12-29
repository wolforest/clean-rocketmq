package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import com.wolfmq.store.server.ha.support.Writer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * a slave whose data doesn't line up with the master's is rejected and left untouched.
 * Nothing is truncated automatically: the mismatch has to be noticed and fixed by hand.
 */
class HAFailFastTest {

    private static final int BLOCK = 64 * 1024;

    @TempDir
    Path tmpDir;

    @Test
    void slaveAheadOfTheMasterIsRejected() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "ahead", 1, 1, false);
        try {
            // the slave holds 128KB (say it kept accepting writes while it was the master),
            // the master only 16KB: the slave's extra data doesn't exist anywhere on the master
            Random random = new Random(11);
            Writer.writeRaw(cluster.getSlave(), 0, Writer.randomBytes(BLOCK, random));
            Writer.writeRaw(cluster.getSlave(), 0, Writer.randomBytes(BLOCK, random));
            Writer.writeRaw(cluster.getMaster(), 0, Writer.randomBytes(16 * 1024, random));

            OffsetCodec codec = cluster.getMaster().getCodec();
            long masterMax = cluster.getMaster().getCommitLogStore().getMaxOffset(0);
            long slaveMax = cluster.getSlave().getCommitLogStore().getMaxOffset(0);
            assertEquals(16 * 1024, codec.decode(masterMax));
            assertEquals(2 * BLOCK, codec.decode(slaveMax));
            Map<String, byte[]> slaveFilesBefore = snapshot(cluster.getSlave(), 0);

            cluster.startSlave();
            var client = cluster.getClients().getClient(0);
            assertTrue(Await.until(() -> client.getHandshakeAttempts().get() >= 3, 30_000),
                "the slave keeps retrying");
            assertTrue(client.getLastReject().startsWith(HandshakeStatus.SLAVE_AHEAD.name()),
                "unexpected rejection: " + client.getLastReject());

            // every connection was closed, nothing was transferred
            assertEquals(ConnectionState.READY, client.getConnectionState());
            assertEquals(0, cluster.getShardRegistry().getShard(0).getConnectionCount());
            assertEquals(0, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
            // an attempt is counted by the client before it reaches the master: wait for the master
            assertTrue(Await.until(() -> cluster.getServer().getHandshakeService().getCount(HandshakeStatus.SLAVE_AHEAD) >= 3,
                10_000), "the master must count every rejected handshake");

            // neither side was moved or truncated
            assertEquals(masterMax, cluster.getMaster().getCommitLogStore().getMaxOffset(0));
            assertEquals(slaveMax, cluster.getSlave().getCommitLogStore().getMaxOffset(0));
            assertSameFiles(slaveFilesBefore, snapshot(cluster.getSlave(), 0));
        } finally {
            cluster.close();
        }
    }

    @Test
    void slaveBehindTheEarliestMasterOffsetIsRejected() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "behind", 1, 1, false);
        try {
            // the master's first file is gone (expired), its data now starts at 1MB
            OffsetCodec codec = cluster.getMaster().getCodec();
            var masterStore = cluster.getMaster().getCommitLogStore();
            byte[] block = Writer.randomBytes(BLOCK, new Random(13));
            assertTrue(masterStore.insert(codec.encode(StorageNode.FILE_SIZE), block, 0, block.length).isSuccess(),
                "an empty shard accepts a file at any aligned start");
            long masterMax = masterStore.getMaxOffset(0);
            assertEquals(StorageNode.FILE_SIZE, codec.decode(masterStore.getMinOffset(0)));

            // the slave still sits at offset 0: everything it holds is older than the master's data
            Writer.writeRaw(cluster.getSlave(), 0, Writer.randomBytes(BLOCK, new Random(17)));
            var slaveStore = cluster.getSlave().getCommitLogStore();
            long slaveMax = slaveStore.getMaxOffset(0);
            assertEquals(BLOCK, codec.decode(slaveMax));
            Map<String, byte[]> slaveFilesBefore = snapshot(cluster.getSlave(), 0);

            cluster.startSlave();
            var client = cluster.getClients().getClient(0);
            assertTrue(Await.until(() -> client.getHandshakeAttempts().get() >= 3, 30_000),
                "the slave keeps retrying");
            assertTrue(client.getLastReject().startsWith(HandshakeStatus.SLAVE_TOO_FAR_BEHIND.name()),
                "unexpected rejection: " + client.getLastReject());

            assertEquals(ConnectionState.READY, client.getConnectionState());
            assertEquals(0, cluster.getShardRegistry().getShard(0).getConnectionCount());
            assertEquals(0, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
            // an attempt is counted by the client before it reaches the master: wait for the master
            assertTrue(Await.until(
                () -> cluster.getServer().getHandshakeService().getCount(HandshakeStatus.SLAVE_TOO_FAR_BEHIND) >= 3, 10_000),
                "the master must count every rejected handshake");

            // the slave's outdated data is neither overwritten nor deleted
            assertEquals(masterMax, masterStore.getMaxOffset(0));
            assertEquals(slaveMax, slaveStore.getMaxOffset(0));
            assertSameFiles(slaveFilesBefore, snapshot(cluster.getSlave(), 0));
        } finally {
            cluster.close();
        }
    }

    private static Map<String, byte[]> snapshot(StorageNode node, int shardId) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        for (String name : StorageNode.listFileNames(node.shardDir(shardId))) {
            files.put(name, Files.readAllBytes(node.shardDir(shardId).resolve(name)));
        }
        return files;
    }

    private static void assertSameFiles(Map<String, byte[]> before, Map<String, byte[]> after) {
        assertEquals(before.keySet(), after.keySet(), "the files of the shard must not change");
        for (Map.Entry<String, byte[]> entry : before.entrySet()) {
            assertArrayEquals(entry.getValue(), after.get(entry.getKey()),
                "file " + entry.getKey() + " must not change");
        }
    }
}
