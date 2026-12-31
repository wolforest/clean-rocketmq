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
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * one negotiation with the master for one shard: it reads the live haAddress, opens and
 * connects the socket, exchanges the handshake frames (both bounded by
 * HANDSHAKE_TIMEOUT_MS), and hands the winner back as a {@link HandshakeTicket}. Every
 * failure records why in lastReject; the client just retries on its own delay. The socket
 * travels only inside the ticket — the client owns it from there on, closed or reused.
 */
@Slf4j
public class MasterHandshake {

    /**
     * value of lastReject while the master's HA address is not known
     */
    private static final String NO_MASTER_HA_ADDRESS = "NO_MASTER_HA_ADDRESS";

    private final StoreConfig storeConfig;
    private final CommitLogStore commitLogStore;
    private final int shardId;
    private final int maxShardingNumber;

    /**
     * why the last attempt was refused, null after a successful handshake
     */
    @Getter
    private volatile String lastReject;
    @Getter
    private final AtomicInteger handshakeAttempts = new AtomicInteger();

    public MasterHandshake(int shardId, StoreConfig storeConfig, CommitLogStore commitLogStore) {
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
            // non-blocking from the start: the handshake bounds itself with a selector, a socket
            // read timeout is not honored by a blocking SocketChannel on every JDK
            channel.configureBlocking(false);
            channel.socket().setSoLinger(false, -1);
            channel.socket().setTcpNoDelay(true);

            long deadline = System.currentTimeMillis() + HAProtocol.HANDSHAKE_TIMEOUT_MS;
            if (!connectWithin(channel, address, deadline)) {
                IOUtil.closeQuietly(channel);
                return HandshakeTicket.rejected();
            }

            long slaveMaxOffset = commitLogStore.getMaxOffset(shardId);
            HandshakeAck ack = exchangeHandshake(channel, address, slaveMaxOffset, deadline);
            if (null == ack || ack.status() != HandshakeStatus.OK) {
                if (null != ack) {
                    recordRejectedAck(ack, address, slaveMaxOffset);
                }
                IOUtil.closeQuietly(channel);
                return HandshakeTicket.rejected();
            }

            this.lastReject = null;
            return HandshakeTicket.accepted(channel, address, slaveMaxOffset, ack);
        } catch (IOException e) {
            // refused, timed out, ...: the master is (still) not there
            lastReject = "CONNECT_FAILED: " + e;
            logConnectFailure(address, e);
            IOUtil.closeQuietly(channel);
            return HandshakeTicket.rejected();
        } catch (RuntimeException e) {
            // an address that isn't host:port, or anything else unexpected. It is retried after
            // the reconnect delay like a refused connect, not in a tight loop
            lastReject = "CONNECT_FAILED: " + e;
            log.error("shard {}: can't connect to master {}: {}", shardId, address, e.toString());
            IOUtil.closeQuietly(channel);
            return HandshakeTicket.rejected();
        }
    }

    /**
     * the negotiation succeeded but the client couldn't start receiving on the channel:
     * recorded and logged like any other connect failure, the next attempt follows as usual
     */
    public void recordConnectFailure(String address, IOException e) {
        lastReject = "CONNECT_FAILED: " + e;
        logConnectFailure(address, e);
    }

    /**
     * the master's HA address is not configured (or not discovered from the registry yet);
     * the rejection reason is warned once, not once per retry
     */
    private void awaitMasterAddress() {
        if (!NO_MASTER_HA_ADDRESS.equals(lastReject)) {
            this.lastReject = NO_MASTER_HA_ADDRESS;
            log.warn("shard {}: waits for the master's HA address (haAddress)", shardId);
        }
    }

    private boolean connectWithin(SocketChannel channel, String address, long deadline) throws IOException {
        SocketAddress socketAddress = NetworkUtil.toSocketAddress(address);
        if (!channel.connect(socketAddress)
            && !NetworkUtil.waitConnected(channel, deadline)) {
            lastReject = "CONNECT_FAILED: not connected within " + HAProtocol.HANDSHAKE_TIMEOUT_MS + "ms";
            return false;
        }
        return true;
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
