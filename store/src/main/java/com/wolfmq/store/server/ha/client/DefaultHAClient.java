package com.wolfmq.store.server.ha.client;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.io.IOUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.client.replication.CommitLogReceiver;
import com.wolfmq.store.server.ha.client.replication.SlaveOffsetReporter;
import com.wolfmq.store.server.ha.client.service.HandshakeTicket;
import com.wolfmq.store.server.ha.client.service.HandshakeInitiator;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.core.monitor.FlowMonitor;
import java.io.IOException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * slave-side thread for ONE shard: it owns the connection to the master and its state machine.
 * <pre>
 *   READY    -> {@link HandshakeInitiator#negotiate()}, A rejection is reported as lastReject
 *               and retried after RECONNECT_DELAY_MS
 *   TRANSFER -> read transfer frames, append them, report the shard's max offset
 * </pre>
 * A master from which nothing is heard for haHouseKeepingInterval, not even a heartbeat,
 * is dropped and looked for again.
 * The master's HA address is read from StoreConfig.haAddress on every attempt (inside the
 * negotiator), so an address refreshed from the registry is picked up with the next (re)connect.
 */
@Slf4j
public class DefaultHAClient extends ServiceThread implements HAClient {

    /**
     * how long to wait before the next attempt to reach the master
     */
    private static final long RECONNECT_DELAY_MS = 1_000;
    /** bounded, so the heartbeat and the housekeeping check run even while the master says nothing */
    private static final int SELECT_TIMEOUT_MS = 1_000;

    @Getter
    private final StoreConfig storeConfig;
    @Getter
    private final CommitLogStore commitLogStore;
    @Getter
    private final int shardId;
    /**
     * Only two states were used in HAClient:
     *  - READY: other state
     *  - TRANSFER: transferring data
     * This is a RocketMQ design, We'll improve it later.
     *
     * @todo decouple connection state and business state
     */
    @Getter
    private volatile ConnectionState connectionState = ConnectionState.READY;
    @Getter
    private final AtomicInteger connectedCount = new AtomicInteger();

    private final HandshakeInitiator handshakeInitiator;

    @Getter private volatile SocketChannel socketChannel;
    private volatile Selector selector;
    @Getter private final FlowMonitor flowMonitor;
    @Getter private final CommitLogReceiver receiver;
    @Getter private final SlaveOffsetReporter reporter;

    public DefaultHAClient(
        int shardId,
        StoreConfig storeConfig,
        CommitLogStore commitLogStore
    ) {
        this.storeConfig = storeConfig;
        this.commitLogStore = commitLogStore;
        this.shardId = shardId;

        this.flowMonitor = new FlowMonitor(storeConfig);
        this.handshakeInitiator = new HandshakeInitiator(shardId, storeConfig, commitLogStore);

        this.reporter = new SlaveOffsetReporter(storeConfig, commitLogStore, shardId);
        this.receiver = new CommitLogReceiver(commitLogStore, shardId, flowMonitor, reporter);

        this.setDaemon(true);
    }

    @Override
    public String getServiceName() {
        return "HAClient-" + shardId;
    }

    @Override
    public void run() {
        startFlowMonitor();

        while (!isStopped()) {
            try {
                if (isConnectingMaster()) {
                    continue;
                }

                if (!receiveFromMaster()) {
                    closeMaster();
                    continue;
                }

                closeMasterIfSilent();
            } catch (Exception e) {
                log.warn("{} error", getServiceName(), e);
                closeMaster();
            }
        }

        releaseResources();
    }

    @Override
    public String getMasterHaAddress() {
        return storeConfig.getHaAddress();
    }

    /**
     * why the last attempt to connect was refused, null after a successful handshake
     */
    public String getLastReject() {
        return handshakeInitiator.getLastReject();
    }

    public AtomicInteger getHandshakeAttempts() {
        return handshakeInitiator.getHandshakeAttempts();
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

    private void startFlowMonitor() {
        try {
            flowMonitor.start();
        } catch (Exception e) {
            log.error("{} flow monitor start failed", getServiceName(), e);
        }
    }

    private boolean isConnectingMaster() throws Exception {
        if (ConnectionState.READY != connectionState) {
            // if state is not ready, state is transfer
            return false;
        }

        if (!connectMaster()) {
            await(RECONNECT_DELAY_MS);
        }

        return true;
    }

    private boolean connectMaster() throws Exception {
        HandshakeTicket ticket = handshakeInitiator.negotiate();
        if (!ticket.accepted()) {
            return false;
        }

        try {
            acceptConnection(ticket);
        } catch (IOException e) {
            // the handshake went through but the reception side couldn't be set up: the
            // reason is recorded like any other connect failure, and retried just the same
            IOUtil.closeQuietly(ticket.channel());
            handshakeInitiator.recordConnectFailure(ticket.address(), e);
            return false;
        }
        return true;
    }

    private void releaseResources() {
        // this thread is the only user of the connection, so it closes it too
        flowMonitor.shutdown(true);
        closeMaster();
        log.info("{} ended", getServiceName());
    }

    private void closeMasterIfSilent() {
        // the master sends a frame, at worst a heartbeat, every haHeartbeatInterval
        if (!isMasterSilent()) {
            return;
        }

        log.warn("shard {}: nothing was heard from the master for {}ms, close the connection",
            shardId, silentForMs());
        closeMaster();
    }

    private void acceptConnection(HandshakeTicket ticket) throws IOException {
        // accepted: receive
        this.socketChannel = ticket.channel();
        this.selector = Selector.open();
        ticket.channel().register(selector, SelectionKey.OP_READ);

        receiver.reset();
        reporter.reset();
        connectedCount.incrementAndGet();
        this.connectionState = ConnectionState.TRANSFER;

        log.info("shard {}: connected to master {}, slaveMaxOffset={}", shardId, ticket.address(), ticket.slaveMaxOffset());
    }

    private boolean receiveFromMaster() throws Exception {
        // this thread alone swaps the socket, the snapshot is what this round works with
        SocketChannel channel = this.socketChannel;

        if (reporter.isTimeToHeartbeat()) {
            if (!reporter.report(channel, commitLogStore.getMaxOffset(shardId))) {
                return false;
            }
        }

        selector.select(SELECT_TIMEOUT_MS);

        if (!receiver.receive(channel)) {
            return false;
        }

        return reporter.report(channel);
    }

    /** how long the master sent nothing, not even a heartbeat */
    private long silentForMs() {
        return System.currentTimeMillis() - receiver.getLastReadTime();
    }

    private boolean isMasterSilent() {
        return silentForMs() > storeConfig.getHaHouseKeepingInterval();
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
