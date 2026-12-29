package com.wolfmq.store.server.ha.core.connection;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.store.server.ha.server.DefaultHAServer;
import com.wolfmq.store.server.ha.server.service.AcceptHandler;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;

/**
 * turns an accepted socket into a live connection of the server: built, pooled, counted,
 * started. A failure anywhere in the assembly travels back to the accept loop, which
 * closes the socket.
 */
@Slf4j
public class ConnectionFactory implements AcceptHandler {

    private final DefaultHAServer server;
    private final StoreConfig storeConfig;
    private final ConnectionPool connectionPool;
    private final AtomicInteger acceptedCount = new AtomicInteger();

    public ConnectionFactory(DefaultHAServer server, StoreConfig storeConfig, ConnectionPool connectionPool) {
        this.server = server;
        this.storeConfig = storeConfig;
        this.connectionPool = connectionPool;
    }

    @Override
    public void handle(SocketChannel socketChannel) throws Exception {
        DefaultHAConnection connection = new DefaultHAConnection(server, socketChannel, storeConfig);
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
