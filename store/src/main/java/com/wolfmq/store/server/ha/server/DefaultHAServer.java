package com.wolfmq.store.server.ha.server;

import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import com.wolfmq.store.server.ha.core.connection.ConnectionFactory;
import com.wolfmq.store.server.ha.core.connection.ConnectionPool;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import com.wolfmq.store.server.ha.server.service.AcceptService;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * the master side of HA: ONE listen port for all shards.
 * The shard a connection belongs to is learned from the slave's handshake.
 *
 * <p>this class is the orchestration: it owns the listen socket and the connection pool,
 * while the shard table lives in {@link ShardRegistry}, the handshake verdict and its
 * outcome counting in {@link HandshakeService}, and the assembly of an accepted socket
 * into a connection in {@link ConnectionFactory}.
 */
@Slf4j
public class DefaultHAServer implements HAServer {
    @Getter
    private final StoreConfig storeConfig;
    @Getter
    private final CommitLogStore commitLogStore;
    @Getter
    private final ShardRegistry shardRegistry;
    @Getter
    private final HandshakeService handshakeService;
    @Getter
    private final ConnectionPool connectionPool;

    /**
     * the port the server listens on, valid once started
     */
    @Getter
    private volatile int port;

    private ServerSocketChannel serverChannel;
    private Selector selector;
    private final ConnectionFactory connectionFactory;
    private final AcceptService acceptService;
    private final AtomicBoolean running = new AtomicBoolean(false);

    /**
     * the shard table, the handshake service and the connection pool are assembled by
     * HABootstrap; only the factory and the accept loop stay here as the server's own
     * machinery: the factory builds connections that name this server as host.
     */
    public DefaultHAServer(
        StoreConfig storeConfig,
        CommitLogStore logStore,
        ShardRegistry shardRegistry,
        HandshakeService handshakeService,
        ConnectionPool connectionPool
    ) {
        this.storeConfig = storeConfig;
        this.commitLogStore = logStore;

        this.port = storeConfig.getHaPort();
        this.shardRegistry = shardRegistry;
        this.handshakeService = handshakeService;
        this.connectionPool = connectionPool;

        this.connectionFactory = new ConnectionFactory(this, storeConfig, connectionPool);
        this.acceptService = new AcceptService(port, connectionFactory);
    }

    /**
     * bind failure propagates: a master that can't listen for its slaves must not start.
     */
    @Override
    public void start() throws Exception {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        try {
            NetworkUtil.ensurePortFree(port);
            serverChannel = ServerSocketChannel.open();
            selector = NetworkUtil.openSelector();

            serverChannel.socket().setReuseAddress(true);
            serverChannel.socket().bind(new InetSocketAddress(port));
            serverChannel.configureBlocking(false);
            serverChannel.register(selector, SelectionKey.OP_ACCEPT);
        } catch (IOException e) {
            handleStartException(e);
        }

        acceptService.start(serverChannel, selector);

        log.info("HA server listening on {}, shards={}", port, shardRegistry.getShardCount());
    }

    @Override
    public void shutdown() {
        if (!running.compareAndSet(true, false)) {
            return;
        }

        closeConnections();
        // the loop is stopped before its channel and selector: it exits on its own
        // flag, not on a ClosedSelectorException
        acceptService.shutdown();

        IOUtil.closeQuietly(serverChannel);
        IOUtil.closeQuietly(selector);

        log.info("HA server stopped, port={}", port);
    }

    @Override
    public List<HAConnection> getConnectionList() {
        return connectionPool.getConnectionList();
    }

    /**
     * @return how many connections were accepted since start
     */
    @Override
    public int getAcceptedCount() {
        return connectionFactory.getAcceptedCount();
    }

    @Override
    public int getConnectionCount() {
        return connectionPool.getConnectionCount();
    }

    private void handleStartException(IOException e) throws IOException {
        running.set(false);
        IOUtil.closeQuietly(serverChannel);
        IOUtil.closeQuietly(selector);

        // "the port is taken" stays a BindException, so that it is told from other IO errors
        if (e instanceof BindException) {
            throw e;
        }
        throw new IOException("HA server failed to bind port " + port, e);
    }

    private void closeConnections() {
        for (HAConnection connection : connectionPool.getConnectionList()) {
            connection.close();
        }
    }
}
