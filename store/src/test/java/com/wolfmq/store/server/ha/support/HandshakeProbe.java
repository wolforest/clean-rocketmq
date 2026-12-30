package com.wolfmq.store.server.ha.support;

import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;

/**
 * connects like a slave, sends a raw frame, reads the ack — for tests that talk to the
 * master's handshake port without a real HAClient.
 */
public final class HandshakeProbe {

    private HandshakeProbe() {
    }

    /**
     * connect like a slave, send a handshake, read the ack. The master closes the connection after it.
     */
    public static HandshakeAck send(int port, Handshake handshake) throws IOException {
        return sendFrame(port, HAProtocol.encodeHandshake(handshake));
    }

    public static HandshakeAck sendFrame(int port, ByteBuffer frame) throws IOException {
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
