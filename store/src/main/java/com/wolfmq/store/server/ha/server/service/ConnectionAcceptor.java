package com.wolfmq.store.server.ha.server.service;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.connection.ConnectionPool;
import com.wolfmq.store.server.ha.core.connection.DefaultHAConnection;
import com.wolfmq.store.server.ha.server.replication.SlaveOffsetReceiver;
import com.wolfmq.store.server.ha.server.replication.CommitLogTransfer;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;

/**
 * the admission desk of the master's connections, in two phases: an accepted socket
 * enters a handshake session, and only a handshake that validated is admitted — the
 * connection plus its two worker threads are assembled here into a pooled, started
 * whole. It receives the master's collaborators as they are, so neither the acceptor
 * nor the connection needs to know the server.
 */
@Slf4j
public class ConnectionAcceptor implements AcceptHandler {

    private final StoreConfig storeConfig;
    private final ConnectionPool connectionPool;
    private final HandshakeService handshakeService;
    private final ShardRegistry shardRegistry;
    private final CommitLogStore commitLogStore;
    private final AtomicInteger acceptedCount = new AtomicInteger();

    public ConnectionAcceptor(
        StoreConfig storeConfig,
        ConnectionPool connectionPool,
        HandshakeService handshakeService,
        ShardRegistry shardRegistry,
        CommitLogStore commitLogStore
    ) {
        this.storeConfig = storeConfig;
        this.connectionPool = connectionPool;
        this.handshakeService = handshakeService;
        this.shardRegistry = shardRegistry;
        this.commitLogStore = commitLogStore;
    }

    @Override
    public void handle(SocketChannel channel) throws Exception {
        acceptedCount.incrementAndGet();

        // the connection is assembled only after the handshake succeeds:
        // the session negotiates on its own thread
        // and calls onHandshakeSucceeded back with the receipt.
        new HandshakeNegotiator(
            channel,
            handshakeService,
            shardRegistry,
            this
        ).start();
    }

    @Override
    public void onHandshakeSucceeded(SocketChannel channel, HandshakeReceipt receipt) {
        DefaultHAConnection connection = new DefaultHAConnection(channel, receipt, connectionPool);
        connectionPool.addConnection(connection);

        log.info("HA server accepted a connection from {}", connection.getClientAddress());
        try {
            // the workers are built here, with what each of them needs: the reader only the
            // config for its housekeeping, the writer the store it pushes from. The transfer
            // registers itself with the shard, the write path wakes it through there
            SlaveOffsetReceiver receiver = new SlaveOffsetReceiver(connection, storeConfig);
            receiver.start();
            CommitLogTransfer transfer = new CommitLogTransfer(
                connection, receipt.shard(), receipt.startOffset(), storeConfig, commitLogStore);
            transfer.start();
        } catch (Exception e) {
            // half assembled: close unwinds the pool and shard entries
            log.error("start HA connection to {} failed", connection.getClientAddress(), e);
            connection.close();
        }
    }

    /**
     * @return how many connections were accepted since start
     */
    public int getAcceptedCount() {
        return acceptedCount.get();
    }
}
