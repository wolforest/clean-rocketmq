package com.wolfmq.store.server.ha.core.connection;

import cn.coderule.common.concurrent.thread.ServiceThread;
import cn.coderule.common.util.io.IOUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.monitor.FlowMonitor;
import com.wolfmq.store.server.ha.server.shard.HAShard;
import com.wolfmq.store.server.ha.server.processor.CommitLogTransfer;
import com.wolfmq.store.server.ha.server.processor.SlaveOffsetReceiver;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.io.IOException;
import java.net.SocketAddress;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * one master-side connection, i.e. one slave's link for one commitLog shard.
 * It is created before the shard is known: the receiver thread does the handshake and binds it.
 */
@Slf4j
public class DefaultHAConnection implements HAConnection {

    @Getter
    private final SocketChannel socketChannel;
    @Getter
    private final String clientAddress;
    private final ConnectionPool connectionPool;

    @Getter
    private volatile ConnectionState connectionState = ConnectionState.HANDSHAKE;
    @Getter
    private volatile int shardId = -1;
    @Getter
    private volatile long slaveAckOffset = -1;

    /**
     * the collaborators the two worker threads (the handshake reader and the transfer
     * writer) work with, assembled by HABootstrap over DefaultHAServer; the connection
     * is the one place that hands them out
     */
    @Getter
    private final StoreConfig storeConfig;
    @Getter
    private final HandshakeService handshakeService;
    @Getter
    private final ShardRegistry shardRegistry;
    @Getter
    private final CommitLogStore commitLogStore;
    @Getter
    private final FlowMonitor flowMonitor;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile HAShard shard;
    private volatile CommitLogTransfer transfer;
    private volatile SlaveOffsetReceiver receiver;

    public DefaultHAConnection(
        SocketChannel socketChannel,
        StoreConfig storeConfig,
        ConnectionPool connectionPool,
        HandshakeService handshakeService,
        ShardRegistry shardRegistry,
        CommitLogStore commitLogStore
    ) {
        this.socketChannel = socketChannel;
        this.storeConfig = storeConfig;
        this.connectionPool = connectionPool;
        this.handshakeService = handshakeService;
        this.shardRegistry = shardRegistry;
        this.commitLogStore = commitLogStore;
        this.clientAddress = describe(socketChannel);
        this.flowMonitor = new FlowMonitor(storeConfig);

        initSocketChannel();
    }

    @Override
    public void start() throws Exception {
        flowMonitor.start();
        receiver = new SlaveOffsetReceiver(this);
        receiver.start();
    }

    /**
     * the handshake succeeded: the connection now belongs to the shard.
     *
     * @param slaveMaxOffset encoded max offset the slave reported in its handshake
     * @param startOffset    encoded offset the transfer starts from
     */
    public void bind(HAShard commitLogShard, long slaveMaxOffset, long startOffset) throws Exception {
        this.shard = commitLogShard;
        this.shardId = commitLogShard.getShardId();
        this.slaveAckOffset = slaveMaxOffset;
        commitLogShard.addConnection(this);
        this.connectionState = ConnectionState.TRANSFER;

        CommitLogTransfer commitLogTransfer = new CommitLogTransfer(this, commitLogShard, startOffset);
        this.transfer = commitLogTransfer;
        commitLogTransfer.start();
    }

    /**
     * the slave reported its max offset of the shard
     */
    public void onSlaveAck(long encodedOffset) {
        this.slaveAckOffset = encodedOffset;
    }

    @Override
    public void wakeupTransfer() {
        CommitLogTransfer commitLogTransfer = this.transfer;
        if (null != commitLogTransfer) {
            commitLogTransfer.wakeup();
        }
    }

    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public boolean isSlaveHealthy(long masterOffset) {
        long slaveAckOffset = this.slaveAckOffset;
        if (slaveAckOffset < 0) {
            return false;
        }
        return masterOffset - slaveAckOffset < storeConfig.getMaxSlaveGap();
    }

    /**
     * ends the connection exactly once: the worker threads are stopped, the socket is closed
     * (what the counterpart threads actually trip over), the entries in the shard and the
     * pool are released, and the flow monitor is joined. A repeated call is a no-op.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        this.connectionState = ConnectionState.SHUTDOWN;
        stopIfPresent(this.receiver);
        stopIfPresent(this.transfer);

        IOUtil.closeQuietly(socketChannel);
        deregister();
        flowMonitor.shutdown(true);

        log.info("HA connection closed, shard={}, client={}", shardId, clientAddress);
    }

    private void initSocketChannel() {
        // the channel is non-blocking since accept: the handshake bounds itself with a
        // selector, a socket read timeout is not honored by a blocking SocketChannel on every JDK
        try {
            socketChannel.socket().setSoLinger(false, -1);
            socketChannel.socket().setTcpNoDelay(true);
        } catch (IOException e) {
            throw new IllegalStateException("configure HA connection failed", e);
        }
    }

    private static String describe(SocketChannel socketChannel) {
        try {
            SocketAddress address = socketChannel.getRemoteAddress();
            return null == address ? "unknown" : address.toString();
        } catch (IOException e) {
            return "unknown";
        }
    }

    /** the workers exist only once start/bind assigned them; the argument read is the snapshot */
    private static void stopIfPresent(ServiceThread worker) {
        if (null != worker) {
            worker.stop();
        }
    }

    /** drop this connection from the shard it was bound to and from the server's pool */
    private void deregister() {
        HAShard boundShard = this.shard;
        if (null != boundShard) {
            boundShard.removeConnection(this);
        }

        if (null != connectionPool) {
            connectionPool.removeConnection(this);
        }
    }
}
