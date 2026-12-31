package com.wolfmq.store.server.ha.server;

import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import com.wolfmq.store.server.ha.server.service.ConnectionAcceptor;
import com.wolfmq.store.server.ha.core.connection.ConnectionPool;
import com.wolfmq.store.server.ha.server.service.AcceptService;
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
 * <p>this class is the orchestration: it owns the listen socket and the accept loop,
 * with the connection pool and the socket-to-connection assembly ({@link ConnectionAcceptor})
 * injected by HABootstrap. The shard table and the handshake verdict never pass through it.
 */
@Slf4j
public class DefaultHAServer implements HAServer {
    @Getter
    private final StoreConfig storeConfig;
    private final ConnectionPool connectionPool;

    /**
     * the port the server listens on, valid once started
     */
    @Getter
    private volatile int port;

    private ServerSocketChannel serverChannel;
    private Selector selector;
    private final ConnectionAcceptor connectionFactory;
    private final AcceptService acceptService;
    private final AtomicBoolean running = new AtomicBoolean(false);

    /**
     * the connection pool and the connection factory are assembled by HABootstrap; only
     * the accept loop stays here as the server's own machinery, running over the factory
     * it is handed.
     */
    public DefaultHAServer(
        StoreConfig storeConfig,
        ConnectionPool connectionPool,
        ConnectionAcceptor connectionFactory
    ) {
        this.storeConfig = storeConfig;

        this.port = storeConfig.getHaPort();
        this.connectionPool = connectionPool;
        this.connectionFactory = connectionFactory;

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

        log.info("HA server listening on {}", port);
    }

    @Override
    public void shutdown() {
        if (!running.compareAndSet(true, false)) {
            return;
        }

        // stop the accept loop first and close the listen socket:
        // a slave that reconnects while the live connections are being closed
        // would otherwise be accepted into a server that is already down,
        // and survive the cleanup behind it.
        // The loop exits on its own flag, not on a ClosedSelectorException.
        acceptService.shutdown();
        IOUtil.closeQuietly(serverChannel);

        connectionPool.closeAllConnections();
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
}
