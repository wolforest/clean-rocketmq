package com.wolfmq.store.server.ha.core.connection;

import cn.coderule.common.util.io.IOUtil;
import com.wolfmq.store.server.ha.server.shard.HAShard;
import com.wolfmq.store.server.ha.server.service.HandshakeReceipt;
import java.io.IOException;
import java.net.SocketAddress;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * one master-side connection, i.e. one slave's link for one commitLog shard: pure state
 * and lifecycle, it owns no thread. It is created already bound — the handshake happens
 * in a HandshakeNegotiator before the connection exists — and the accept handler builds the
 * two workers and starts them; they end themselves when the socket closes.
 */
@Slf4j
public class DefaultHAConnection implements HAConnection {

    @Getter
    private final SocketChannel socketChannel;
    @Getter
    private final String clientAddress;
    private final ConnectionPool connectionPool;

    @Getter
    private volatile ConnectionState connectionState = ConnectionState.TRANSFER;
    @Getter
    private final int shardId;
    @Getter
    private volatile long slaveAckOffset;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final HAShard shard;

    public DefaultHAConnection(
        SocketChannel socketChannel,
        HandshakeReceipt receipt,
        ConnectionPool connectionPool
    ) {
        this.socketChannel = socketChannel;
        this.shard = receipt.shard();
        this.shardId = receipt.shard().getShardId();
        this.slaveAckOffset = receipt.slaveAckOffset();
        this.connectionPool = connectionPool;
        this.clientAddress = describe(socketChannel);

        // constructed bound: this is the one place the shard gains the connection
        shard.addConnection(this);

        initSocketChannel();
    }

    @Override
    public void onSlaveAck(long encodedOffset) {
        this.slaveAckOffset = encodedOffset;
    }

    @Override
    public boolean isClosed() {
        return closed.get();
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

        IOUtil.closeQuietly(socketChannel);
        deregister();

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

    /** drop this connection from the shard it was bound to and from the server's pool */
    private void deregister() {
        shard.removeConnection(this);
        connectionPool.removeConnection(this);
    }
}
