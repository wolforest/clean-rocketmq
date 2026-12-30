package com.wolfmq.store.server.ha.server.service;

import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeResult;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.io.IOException;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import lombok.extern.slf4j.Slf4j;

/**
 * the negotiation phase of a connection, run on its own thread before any connection
 * object exists: read the slave's handshake, validate it, answer with the ack — and on
 * success hand the outcome to the accept handler, which assembles the connection from it.
 * A session that fails for any reason just closes the socket.
 */
@Slf4j
public class HandshakeNegotiator {

    private final SocketChannel socketChannel;
    private final String clientAddress;
    private final HandshakeService handshakeService;
    private final ShardRegistry shardRegistry;
    private final AcceptHandler handler;

    public HandshakeNegotiator(
        SocketChannel socketChannel,
        HandshakeService handshakeService,
        ShardRegistry shardRegistry,
        AcceptHandler handler
    ) {
        this.socketChannel = socketChannel;
        this.clientAddress = describe(socketChannel);
        this.handshakeService = handshakeService;
        this.shardRegistry = shardRegistry;
        this.handler = handler;
    }

    public void start() {
        Thread thread = new Thread(this::run, "HAHandshake-" + clientAddress);
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try {
            HandshakeReceipt outcome = negotiate();
            if (null != outcome) {
                handler.onHandshakeSucceeded(socketChannel, outcome);
            } else {
                IOUtil.closeQuietly(socketChannel);
            }
        } catch (Exception e) {
            log.error("handshake with {} failed", clientAddress, e);
            IOUtil.closeQuietly(socketChannel);
        }
    }

    /**
     * the negotiation itself: bounded by a deadline, answered with an ack either way —
     * a rejected slave is told why, with both sides' held ranges for the diagnosis.
     *
     * @return the outcome on success, null when the session ends with a closed socket
     */
    private HandshakeReceipt negotiate() {
        int timeoutMs = HAProtocol.HANDSHAKE_TIMEOUT_MS;
        long deadline = System.currentTimeMillis() + timeoutMs;

        ByteBuffer buffer = ByteBuffer.allocate(HAProtocol.HANDSHAKE_SIZE);
        if (!NetworkUtil.readFully(socketChannel, buffer, deadline)) {
            handshakeService.record(HandshakeStatus.INVALID_HANDSHAKE);
            log.warn("handshake with {} failed: no complete handshake in {}ms", clientAddress, timeoutMs);
            // nothing was decoded: there is no handshake to answer
            return null;
        }
        buffer.flip();

        Handshake handshake = HAProtocol.decodeHandshake(buffer);
        HandshakeResult result = null == handshake
            ? HandshakeResult.reject(HandshakeStatus.INVALID_HANDSHAKE)
            : handshakeService.validate(handshake);
        handshakeService.record(result.status());

        HandshakeAck ack = handshakeService.buildAck(handshake, result);
        NetworkUtil.writeFully(socketChannel, HAProtocol.encodeHandshakeAck(ack), deadline);

        if (result.status() != HandshakeStatus.OK) {
            logRejected(result, handshake, ack);
            return null;
        }

        return new HandshakeReceipt(
            shardRegistry.getShard(handshake.shardId()),
            handshake.slaveMaxOffset(),
            result.startOffset()
        );
    }

    /** why the slave was refused, with both sides' held ranges for the diagnosis */
    private void logRejected(HandshakeResult result, Handshake handshake, HandshakeAck ack) {
        log.error("slave {} rejected: status={}, shard={}, slaveMaxOffset={}, master[min={}, max={}]",
            clientAddress, result.status(),
            null == handshake ? -1 : handshake.shardId(),
            null == handshake ? -1 : handshake.slaveMaxOffset(),
            ack.masterMinOffset(), ack.masterMaxOffset());
    }

    private static String describe(SocketChannel socketChannel) {
        try {
            SocketAddress address = socketChannel.getRemoteAddress();
            return null == address ? "unknown" : address.toString();
        } catch (IOException e) {
            return "unknown";
        }
    }
}
