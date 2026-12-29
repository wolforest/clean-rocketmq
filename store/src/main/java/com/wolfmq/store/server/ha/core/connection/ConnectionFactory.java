package com.wolfmq.store.server.ha.core.connection;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.server.service.AcceptHandler;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;

/**
 * turns an accepted socket into a live connection of the server: built, pooled, counted,
 * started. It receives the master's collaborators as they are, so neither the factory nor
 * the connection needs to know the server. A failure anywhere in the assembly travels
 * back to the accept loop, which closes the socket.
 */
@Slf4j
public class ConnectionFactory implements AcceptHandler {

    private final StoreConfig storeConfig;
    private final ConnectionPool connectionPool;
    private final HandshakeService handshakeService;
    private final ShardRegistry shardRegistry;
    private final CommitLogStore commitLogStore;
    private final AtomicInteger acceptedCount = new AtomicInteger();

    public ConnectionFactory(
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
    public void handle(SocketChannel socketChannel) throws Exception {
        DefaultHAConnection connection = new DefaultHAConnection(
            socketChannel, storeConfig, connectionPool, handshakeService, shardRegistry, commitLogStore);
        connectionPool.addConnection(connection);
        acceptedCount.incrementAndGet();

        log.info("HA server accepted a connection from {}", connection.getClientAddress());
        connection.start();
    }

    /**
     * @return how many connections were accepted since start
     */
    public int getAcceptedCount() {
        return acceptedCount.get();
    }
}
