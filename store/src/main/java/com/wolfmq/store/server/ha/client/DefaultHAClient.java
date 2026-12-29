package com.wolfmq.store.server.ha.client;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.client.replication.CommitLogReceiver;
import com.wolfmq.store.server.ha.client.replication.SlaveOffsetReporter;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.core.monitor.FlowMonitor;
import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import java.io.IOException;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * slave-side thread for ONE shard: it owns one connection to the master.
 * <pre>
 *   READY    -> connect + handshake, both bounded by HANDSHAKE_TIMEOUT_MS. A rejection is
 *               reported as lastReject and retried
 *   TRANSFER -> read transfer frames, append them, report the shard's max offset
 * </pre>
 * A master from which nothing is heard for haHouseKeepingInterval, not even a heartbeat,
 * is dropped and looked for again.
 * The master's HA address is read from StoreConfig.haAddress on every attempt, so an address
 * refreshed from the registry is picked up with the next (re)connect.
 */
@Slf4j
public class DefaultHAClient extends ServiceThread implements HAClient {

    /**
     * how long to wait before the next attempt to reach the master
     */
    private static final long RECONNECT_DELAY_MS = 1_000;

    /**
     * value of lastReject while the master's HA address is not known
     */
    private static final String NO_MASTER_HA_ADDRESS = "NO_MASTER_HA_ADDRESS";

    @Getter
    private final StoreConfig storeConfig;
    @Getter
    private final CommitLogStore commitLogStore;
    @Getter
    private final int shardId;
    @Getter
    private final OffsetCodec codec;
    private final int maxShardingNumber;

    @Getter
    private volatile ConnectionState connectionState = ConnectionState.READY;
    /**
     * why the last attempt to connect was refused, null after a successful handshake
     */
    @Getter
    private volatile String lastReject;
    @Getter
    private final AtomicInteger handshakeAttempts = new AtomicInteger();
    @Getter
    private final AtomicInteger connectedCount = new AtomicInteger();

    @Getter private volatile SocketChannel socketChannel;
    private volatile Selector selector;
    @Getter private final FlowMonitor flowMonitor;
    @Getter private final CommitLogReceiver receiver;
    @Getter private final SlaveOffsetReporter reporter;

    public DefaultHAClient(
        StoreConfig storeConfig,
        CommitLogStore commitLogStore,
        int shardId,
        int maxShardingNumber
    ) {
        this.storeConfig = storeConfig;
        this.commitLogStore = commitLogStore;
        this.shardId = shardId;
        this.maxShardingNumber = maxShardingNumber;
        this.codec = new OffsetCodec(shardId, maxShardingNumber);

        this.flowMonitor = new FlowMonitor(storeConfig);
        this.receiver = new CommitLogReceiver(this);
        this.reporter = new SlaveOffsetReporter(this);
        this.setDaemon(true);
    }

    @Override
    public String getServiceName() {
        return "HAClient-" + shardId;
    }

    @Override
    public void run() {
        try {
            flowMonitor.start();
        } catch (Exception e) {
            log.error("{} flow monitor start failed", getServiceName(), e);
        }

        while (!isStopped()) {
            try {
                if (ConnectionState.READY == connectionState) {
                    if (!connectMaster()) {
                        await(RECONNECT_DELAY_MS);
                    }
                    continue;
                }

                if (!transferFromMaster()) {
                    closeMaster();
                    continue;
                }

                // the master sends a frame, at worst a heartbeat, every haHeartbeatInterval
                long interval = System.currentTimeMillis() - receiver.getLastReadTime();
                if (interval > storeConfig.getHaHouseKeepingInterval()) {
                    log.warn("shard {}: nothing was heard from the master for {}ms, close the connection",
                        shardId, interval);
                    closeMaster();
                }
            } catch (Exception e) {
                log.warn("{} error", getServiceName(), e);
                closeMaster();
            }
        }

        // this thread is the only user of the connection, so it closes it too
        flowMonitor.shutdown(true);
        closeMaster();
        log.info("{} ended", getServiceName());
    }

    @Override
    public String getMasterHaAddress() {
        return storeConfig.getHaAddress();
    }

    private boolean connectMaster() throws Exception {
        String address = storeConfig.getHaAddress();
        if (null == address || address.isBlank()) {
            awaitMasterAddress();
            return false;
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
                return false;
            }

            long slaveMaxOffset = commitLogStore.getMaxOffset(shardId);
            HandshakeAck ack = exchangeHandshake(channel, address, slaveMaxOffset, deadline);
            if (null == ack || ack.status() != HandshakeStatus.OK) {
                if (null != ack) {
                    recordRejectedAck(ack, address, slaveMaxOffset);
                }
                IOUtil.closeQuietly(channel);
                return false;
            }

            acceptConnection(channel, address, slaveMaxOffset);
            return true;
        } catch (IOException e) {
            // refused, timed out, ...: the master is (still) not there
            lastReject = "CONNECT_FAILED: " + e;
            logConnectFailure(address, e);
            IOUtil.closeQuietly(channel);
            return false;
        } catch (RuntimeException e) {
            // an address that isn't host:port, or anything else unexpected. It is retried after
            // the reconnect delay like a refused to connect, not in a tight loop
            lastReject = "CONNECT_FAILED: " + e;
            log.error("shard {}: can't connect to master {}: {}", shardId, address, e.toString());
            IOUtil.closeQuietly(channel);
            return false;
        }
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

    private void acceptConnection(SocketChannel channel, String address, long slaveMaxOffset) throws IOException {
        // accepted: receive
        this.socketChannel = channel;
        this.selector = Selector.open();
        channel.register(selector, SelectionKey.OP_READ);

        receiver.reset();
        reporter.reset();
        lastReject = null;
        connectedCount.incrementAndGet();
        this.connectionState = ConnectionState.TRANSFER;

        log.info("shard {}: connected to master {}, slaveMaxOffset={}", shardId, address, slaveMaxOffset);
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

    private boolean transferFromMaster() throws Exception {
        if (reporter.isTimeToHeartbeat()) {
            if (!reporter.report(commitLogStore.getMaxOffset(shardId))) {
                return false;
            }
        }

        selector.select(1000);

        if (!receiver.receive()) {
            return false;
        }

        return reporter.report();
    }

    /**
     * ask to drop the connection: the client goes back to READY and reconnects.
     * May be called from any thread. Only the socket is closed here, it makes the client's
     * own thread fail its next read; the state and the buffers are reset by that thread alone,
     * so the two never race over them.
     */
    public void disconnect() {
        IOUtil.closeQuietly(this.socketChannel);
    }

    /**
     * drop the connection and reset what belongs to it. Only the client's own thread calls it.
     */
    private void closeMaster() {
        this.connectionState = ConnectionState.READY;

        SocketChannel channel = this.socketChannel;
        this.socketChannel = null;

        Selector currentSelector = this.selector;
        this.selector = null;

        if (null != currentSelector) {
            IOUtil.closeQuietly(currentSelector);
        }
        // closing the channel cancels its keys, the selector is closed anyway
        IOUtil.closeQuietly(channel);

        receiver.reset();
    }
}
