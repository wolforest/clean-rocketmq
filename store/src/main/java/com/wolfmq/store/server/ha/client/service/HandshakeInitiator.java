package com.wolfmq.store.server.ha.client.service;

import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * initiates the handshake with the master for one shard: it reads the live haAddress, opens
 * and connects the socket, exchanges the handshake frames (both bounded by
 * HANDSHAKE_TIMEOUT_MS), and hands the winner back as a {@link HandshakeTicket}. Every
 * failure records why in lastReject; the client just retries on its own delay. The socket
 * travels only inside the ticket — the client owns it from there on, closed or reused.
 */
@Slf4j
public class HandshakeInitiator {
    private static final String NO_MASTER_HA_ADDRESS = "NO_MASTER_HA_ADDRESS";

    private final StoreConfig storeConfig;
    private final CommitLogStore commitLogStore;
    private final int shardId;
    private final int maxShardingNumber;

    @Getter
    private volatile String lastReject;
    @Getter
    private final AtomicInteger handshakeAttempts = new AtomicInteger();

    public HandshakeInitiator(int shardId, StoreConfig storeConfig, CommitLogStore commitLogStore) {
        this.storeConfig = storeConfig;
        this.commitLogStore = commitLogStore;
        this.shardId = shardId;
        this.maxShardingNumber = storeConfig.getCommit().getMaxShardingNumber();
    }

    public HandshakeTicket negotiate() throws Exception {
        String address = storeConfig.getHaAddress();
        if (null == address || address.isBlank()) {
            awaitMasterAddress();
            return HandshakeTicket.rejected();
        }

        handshakeAttempts.incrementAndGet();
        SocketChannel channel = SocketChannel.open();
        try {
            initSocketChannel(channel);

            HandshakeTicket ticket = connectAndExchange(channel, address);
            if (ticket.accepted()) {
                return ticket;
            }
        } catch (IOException e) {
            recordConnectFailure(address, e);
        } catch (RuntimeException e) {
            lastReject = "CONNECT_FAILED: " + e;
            log.error("shard {}: can't connect to master {}: {}", shardId, address, e.toString());
        }

        IOUtil.closeQuietly(channel);
        return HandshakeTicket.rejected();
    }

    /**
     * record and log why connecting to {@code address} failed; the next attempt follows after
     * the client's reconnect delay. Used by {@link #negotiate()}'s own IOException path, and by
     * the client when the handshake went through but receiving couldn't start.
     */
    public void recordConnectFailure(String address, IOException e) {
        // refused, timed out, ...: the master is (still) not there
        lastReject = "CONNECT_FAILED: " + e;
        logConnectFailure(address, e);
    }

    private void initSocketChannel(SocketChannel channel) throws IOException {
        // non-blocking from the start: the handshake bounds itself with a selector, a socket
        // read timeout is not honored by a blocking SocketChannel on every JDK
        channel.configureBlocking(false);
        channel.socket().setSoLinger(false, -1);
        channel.socket().setTcpNoDelay(true);
    }

    /**
     * the master's HA address is not configured (or not discovered from the registry yet);
     * the rejection reason is warned once, not once per retry
     */
    private void awaitMasterAddress() {
        if (NO_MASTER_HA_ADDRESS.equals(lastReject)) {
            // already waiting on this reason: the warning belongs to the first attempt only
            return;
        }
        this.lastReject = NO_MASTER_HA_ADDRESS;
        log.warn("shard {}: waits for the master's HA address (haAddress)", shardId);
    }

    /**
     * on an opened channel: connect, exchange the handshake frames and judge the ack, all
     * bounded by one deadline. Every rejection leaves its reason in lastReject; the caller
     * owns the channel until a ticket wins it.
     */
    private HandshakeTicket connectAndExchange(SocketChannel channel, String address) throws IOException {
        long deadline = System.currentTimeMillis() + HAProtocol.HANDSHAKE_TIMEOUT_MS;
        if (!connectWithin(channel, address, deadline)) {
            return HandshakeTicket.rejected();
        }

        long slaveMaxOffset = commitLogStore.getMaxOffset(shardId);
        HandshakeAck ack = exchangeHandshake(channel, address, slaveMaxOffset, deadline);

        if (isAckInvalid(ack, address, slaveMaxOffset)) {
            return HandshakeTicket.rejected();
        }

        this.lastReject = null;
        return HandshakeTicket.accepted(channel, address, slaveMaxOffset, ack);
    }

    private boolean isAckInvalid(HandshakeAck ack, String address, long slaveMaxOffset) {
        // no ack at all: the exchange itself didn't go through, exchangeHandshake recorded why
        if (null == ack) {
            return true;
        }

        // an ack that says no: the master refused this slave, the verdict is worth recording
        if (ack.status() != HandshakeStatus.OK) {
            recordRejectedAck(ack, address, slaveMaxOffset);
            return true;
        }

        return false;
    }

    private boolean connectWithin(SocketChannel channel, String address, long deadline) throws IOException {
        if (channel.connect(NetworkUtil.toSocketAddress(address))) {
            return true;
        }
        // the connection is still in flight on a non-blocking channel: wait it out, bounded
        if (NetworkUtil.waitConnected(channel, deadline)) {
            return true;
        }
        lastReject = "CONNECT_FAILED: not connected within " + HAProtocol.HANDSHAKE_TIMEOUT_MS + "ms";
        return false;
    }

    /**
     * send the slave's handshake and receive the master's ack, both bounded by the deadline.
     * The ack is returned even when the master rejected the slave — {@code null} means the
     * exchange itself didn't complete, lastReject carries why
     */
    private HandshakeAck exchangeHandshake(SocketChannel channel, String address, long slaveMaxOffset, long deadline) {
        Handshake handshake = new Handshake(shardId, maxShardingNumber, slaveMaxOffset);
        if (!NetworkUtil.writeFully(channel, HAProtocol.encodeHandshake(handshake), deadline)) {
            lastReject = "NO_HANDSHAKE_ACK";
            return null;
        }

        ByteBuffer ackBuffer = ByteBuffer.allocate(HAProtocol.HANDSHAKE_ACK_SIZE);
        if (!NetworkUtil.readFully(channel, ackBuffer, deadline)) {
            lastReject = "NO_HANDSHAKE_ACK";
            return null;
        }
        ackBuffer.flip();

        HandshakeAck ack = HAProtocol.decodeHandshakeAck(ackBuffer);
        if (null == ack) {
            lastReject = "INVALID_HANDSHAKE_ACK";
            log.error("shard {}: master {} sent an unknown handshake ack", shardId, address);
        }
        return ack;
    }

    private void recordRejectedAck(HandshakeAck ack, String address, long slaveMaxOffset) {
        lastReject = String.format("%s: shard=%d, slave[min=%d, max=%d], master[min=%d, max=%d]",
            ack.status(), shardId,
            commitLogStore.getMinOffset(shardId), slaveMaxOffset,
            ack.masterMinOffset(), ack.masterMaxOffset());
        log.error("shard {}: handshake rejected by master {}: {}", shardId, address, lastReject);
    }

    /**
     * a master that is down is refused once a second: the first failure and one a minute are
     * worth a warning, the rest is debugged
     */
    private void logConnectFailure(String address, IOException e) {
        int attempt = handshakeAttempts.get();
        if (1 == attempt || 0 == attempt % 60) {
            log.warn("shard {}: connect to master {} failed: {}", shardId, address, e.toString());
        } else {
            log.debug("shard {}: connect to master {} failed: {}", shardId, address, e.toString());
        }
    }
}
