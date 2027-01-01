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
    private final HandshakeArbiter handshakeArbiter;
    private final ShardRegistry shardRegistry;
    private final AcceptHandler handler;

    public HandshakeNegotiator(
        SocketChannel socketChannel,
        HandshakeArbiter handshakeArbiter,
        ShardRegistry shardRegistry,
        AcceptHandler handler
    ) {
        this.socketChannel = socketChannel;
        this.clientAddress = describe(socketChannel);
        this.handshakeArbiter = handshakeArbiter;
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
            HandshakeReceipt receipt = negotiate();
            if (null != receipt) {
                handler.onHandshakeSucceeded(socketChannel, receipt);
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
     * @return the receipt on success, null when the session ends with a closed socket
     */
    private HandshakeReceipt negotiate() {
        long deadline = System.currentTimeMillis() + HAProtocol.HANDSHAKE_TIMEOUT_MS;
        ByteBuffer buffer = ByteBuffer.allocate(HAProtocol.HANDSHAKE_SIZE);

        if (!readHandshake(buffer, deadline)) {
            return null;
        }

        Handshake handshake = HAProtocol.decodeHandshake(buffer.flip());
        HandshakeResult result = judge(handshake);
        respond(handshake, result, deadline);

        if (result.status() != HandshakeStatus.OK || null == handshake) {
            return null;
        }

        return issueReceipt(handshake, result);
    }

    /**
     * read the slave's handshake within the deadline. Nothing was decoded when this
     * fails: there is no handshake to answer, only the outcome to count.
     *
     * @return whether a complete handshake frame was read into the buffer
     */
    private boolean readHandshake(ByteBuffer buffer, long deadline) {
        if (NetworkUtil.readFully(socketChannel, buffer, deadline)) {
            return true;
        }

        handshakeArbiter.record(HandshakeStatus.INVALID_HANDSHAKE);
        log.warn("handshake with {} failed: no complete handshake in {}ms",
            clientAddress, HAProtocol.HANDSHAKE_TIMEOUT_MS);
        return false;
    }

    /**
     * judge the handshake against the shard.
     * An undecodable frame (null from decode) is judged invalid rather than left unanswered.
     */
    private HandshakeResult judge(Handshake handshake) {
        HandshakeResult result = null == handshake
            ? HandshakeResult.reject(HandshakeStatus.INVALID_HANDSHAKE)
            : handshakeArbiter.validate(handshake);

        handshakeArbiter.record(result.status());
        return result;
    }

    /**
     * answer the negotiation either way:
     *  - the ack carries the verdict;
     *  - and a rejected slave is told why;
     * with both sides' held ranges for the diagnosis
     */
    private void respond(Handshake handshake, HandshakeResult result, long deadline) {
        HandshakeAck ack = handshakeArbiter.buildAck(handshake, result);
        NetworkUtil.writeFully(socketChannel, HAProtocol.encodeHandshakeAck(ack), deadline);

        if (result.status() != HandshakeStatus.OK) {
            logRejected(result, handshake, ack);
        }
    }

    /** the negotiation was accepted: mint the receipt the acceptor assembles the connection from */
    private HandshakeReceipt issueReceipt(Handshake handshake, HandshakeResult result) {
        return new HandshakeReceipt(
            shardRegistry.getShard(handshake.shardId()),
            handshake.slaveMaxOffset(),
            result.startOffset()
        );
    }

    /** why the slave was refused, with both sides' held ranges for the diagnosis */
    private void logRejected(HandshakeResult result, Handshake handshake, HandshakeAck ack) {
        // an undecodable frame carries no shard or offset to name
        int shardId = null == handshake ? -1 : handshake.shardId();
        long slaveMaxOffset = null == handshake ? -1 : handshake.slaveMaxOffset();

        log.error("slave {} rejected: status={}, shard={}, slaveMaxOffset={}, master[min={}, max={}]",
            clientAddress, result.status(), shardId, slaveMaxOffset,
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
