package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.DefaultHAServer;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HaCluster;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * one listen port, every shard of a slave gets its own connection,
 * the master learns the shard from the handshake. A slave whose handshake doesn't line up
 * with the master is rejected and told why.
 */
class HAServerHandshakeTest {

    @TempDir
    Path tmpDir;

    @Test
    void everyShardGetsItsOwnConnection() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "three-shards", 3, 3, true);
        try {
            assertTrue(cluster.awaitAllConnected(10_000), "the slave's three shards did not connect");

            // 3 shards -> 3 connections, exactly one per shard
            assertEquals(3, cluster.getServer().getAcceptedCount());
            assertEquals(3, cluster.getClients().connectedCount());
            for (int shardId = 0; shardId < 3; shardId++) {
                assertEquals(1, cluster.getShardRegistry().getShard(shardId).getConnectionCount(),
                    "connections of shard " + shardId);
            }
            assertEquals(3, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
            assertEquals(0, rejectedHandshakes(cluster.getServer()));

            // an empty shard starts at the master's min offset, which is encode(0, shardId)
            for (int shardId = 0; shardId < 3; shardId++) {
                long minOffset = cluster.getMaster().getCommitLogStore().getMinOffset(shardId);
                assertEquals(shardId, minOffset);
                assertEquals(shardId, cluster.getMaster().getCodec().shardIdOf(minOffset));
            }
        } finally {
            cluster.close();
        }
    }

    @Test
    void unknownShardIsRejected() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "bad-shard", 3, 3, false);
        try {
            HandshakeAck ack = rawHandshake(cluster.getServer().getPort(),
                new Handshake(99, 3, 0L));

            assertEquals(HandshakeStatus.INVALID_SHARD, ack.status());
            assertEquals(1, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.INVALID_SHARD));
            assertEquals(0, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
            assertTrue(Await.until(() -> cluster.getServer().getConnectionCount() == 0, 5_000),
                "a rejected connection is closed");
        } finally {
            cluster.close();
        }
    }

    @Test
    void shardingNumberMismatchIsRejected() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "bad-sharding", 3, 3, false);
        try {
            // offsets are only comparable when both sides encode them the same way
            HandshakeAck ack = rawHandshake(cluster.getServer().getPort(),
                new Handshake(0, 7, 0L));

            assertEquals(HandshakeStatus.SHARDING_MISMATCH, ack.status());
            assertEquals(0, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
        } finally {
            cluster.close();
        }
    }

    @Test
    void offsetOfAnotherShardIsRejected() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "bad-offset", 3, 3, false);
        try {
            // claims shard 1 but reports an offset that decodes to shard 2
            long offsetOfShard2 = cluster.getMaster().getCodec().encode(1024, 2);
            HandshakeAck ack = rawHandshake(cluster.getServer().getPort(),
                new Handshake(1, 3, offsetOfShard2));

            assertEquals(HandshakeStatus.INVALID_SHARD, ack.status());
        } finally {
            cluster.close();
        }
    }

    @Test
    void garbageIsRejectedWithoutCrashingTheMaster() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "garbage", 3, 3, false);
        try {
            int port = cluster.getServer().getPort();

            // 22 bytes that are not a handshake: wrong magic
            byte[] garbage = new byte[HAProtocol.HANDSHAKE_SIZE];
            new Random(1).nextBytes(garbage);
            HandshakeAck ack = rawFrame(port, ByteBuffer.wrap(garbage));
            assertEquals(HandshakeStatus.INVALID_HANDSHAKE, ack.status());

            // a client that connects and says nothing: the handshake times out after
            // HAProtocol.HANDSHAKE_TIMEOUT_MS and the master closes the connection
            long begin = System.currentTimeMillis();
            try (SocketChannel silent = SocketChannel.open()) {
                silent.configureBlocking(false);
                assertTrue(silent.connect(new InetSocketAddress("127.0.0.1", port))
                        || NetworkUtil.waitConnected(silent, begin + 10_000), "could not connect");
                long deadline = begin + HAProtocol.HANDSHAKE_TIMEOUT_MS + 10_000;
                assertTrue(!NetworkUtil.readFully(silent, ByteBuffer.allocate(1), deadline),
                    "the master must close the silent connection");
            }
            long waited = System.currentTimeMillis() - begin;
            assertTrue(waited >= HAProtocol.HANDSHAKE_TIMEOUT_MS - 200,
                "the silent client was closed too early: " + waited + "ms");

            // a client that disconnects halfway through the handshake
            try (SocketChannel partial = SocketChannel.open()) {
                partial.configureBlocking(true);
                partial.connect(new InetSocketAddress("127.0.0.1", port));
                partial.write(ByteBuffer.wrap(new byte[HAProtocol.HANDSHAKE_SIZE / 2]));
            }

            // all three bad attempts were counted as an invalid handshake
            assertTrue(
                Await.until(
                    () -> cluster.getServer().getHandshakeService().getCount(HandshakeStatus.INVALID_HANDSHAKE) >= 3,
                    10_000
                ),
                "handshakes counted: " + cluster.getServer().getHandshakeService().getCount(HandshakeStatus.INVALID_HANDSHAKE));
            assertEquals(3, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.INVALID_HANDSHAKE));
            assertTrue(Await.until(() -> cluster.getServer().getConnectionCount() == 0, 5_000),
                "every rejected connection is closed");

            // the master is still fine and accepts a valid slave afterwards
            cluster.startSlave();
            assertTrue(cluster.awaitAllConnected(10_000), "the master must keep working");
            assertEquals(3, cluster.getServer().getHandshakeService().getCount(HandshakeStatus.OK));
        } finally {
            cluster.close();
        }
    }

    static int rejectedHandshakes(DefaultHAServer server) {
        int rejected = 0;
        for (HandshakeStatus status : HandshakeStatus.values()) {
            if (status != HandshakeStatus.OK) {
                rejected += server.getHandshakeService().getCount(status);
            }
        }
        return rejected;
    }

    /**
     * connect like a slave, send a handshake, read the ack. The master closes the connection after it.
     */
    private static HandshakeAck rawHandshake(int port, Handshake handshake) throws IOException {
        return rawFrame(port, HAProtocol.encodeHandshake(handshake));
    }

    private static HandshakeAck rawFrame(int port, ByteBuffer frame) throws IOException {
        try (SocketChannel channel = SocketChannel.open()) {
            // non-blocking, bounded by a deadline like the real slave's handshake.
            // connect() returns false while the connection is still being established
            channel.configureBlocking(false);
            long deadline = System.currentTimeMillis() + 10_000;
            assertTrue(channel.connect(new InetSocketAddress("127.0.0.1", port))
                    || NetworkUtil.waitConnected(channel, deadline),
                "could not connect to the master");

            assertTrue(NetworkUtil.writeFully(channel, frame, deadline), "handshake not written");

            ByteBuffer ackBuffer = ByteBuffer.allocate(HAProtocol.HANDSHAKE_ACK_SIZE);
            assertTrue(NetworkUtil.readFully(channel, ackBuffer, deadline), "no handshake ack");
            ackBuffer.flip();
            HandshakeAck ack = HAProtocol.decodeHandshakeAck(ackBuffer);

            // after the ack the master closes the connection: the read ends with EOF.
            // A master that keeps the connection would give up at the deadline instead
            assertTrue(!NetworkUtil.readFully(channel, ByteBuffer.allocate(1), deadline),
                "the master must close the rejected connection");

            if (null == ack) {
                throw new AssertionError("the ack is not decodable");
            }
            return ack;
        }
    }
}
