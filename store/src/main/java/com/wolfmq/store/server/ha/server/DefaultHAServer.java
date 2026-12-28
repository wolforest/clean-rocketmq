package com.wolfmq.store.server.ha.server;

import cn.coderule.common.util.io.IOUtil;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.core.connection.DefaultHAConnection;
import com.wolfmq.store.server.ha.core.connection.HAConnection;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeResult;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.connection.ConnectionPool;
import com.wolfmq.store.server.ha.server.connection.HAShard;
import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * the master side of HA: ONE listen port for all shards.
 * The shard a connection belongs to is learned from the slave's handshake.
 */
@Slf4j
public class DefaultHAServer implements HAServer {

    @Getter
    private final StoreConfig storeConfig;
    private final CommitLogStore commitLogStore;
    @Getter
    private final int maxShardingNumber;
    private final List<HAShard> shards;
    @Getter
    private final ConnectionPool connectionPool = new ConnectionPool();

    /**
     * the port the server listens on, valid once started
     */
    @Getter
    private volatile int port;

    private ServerSocketChannel serverChannel;
    private Selector selector;
    private Thread acceptThread;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private final AtomicInteger acceptedCount = new AtomicInteger();
    private final Map<HandshakeStatus, AtomicInteger> handshakeOutcomes;

    public DefaultHAServer(StoreConfig storeConfig, CommitLogStore logAPI) {
        this.storeConfig = storeConfig;
        this.commitLogStore = logAPI;

        this.port = storeConfig.getHaPort();
        CommitConfig commitConfig = storeConfig.getCommit();
        this.maxShardingNumber = commitConfig.getMaxShardingNumber();

        this.shards = initShards(commitConfig.getShardingNumber());
        this.handshakeOutcomes = initHandshakeOutcomes();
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

        startAcceptLoop();

        log.info("HA server listening on {}, shards={}", port, shards.size());
    }

    private void startAcceptLoop() {
        acceptThread = new Thread(this::acceptLoop, "HA-Accept-" + port);
        acceptThread.setDaemon(true);
        acceptThread.start();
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

    @Override
    public void shutdown() {
        if (!running.compareAndSet(true, false)) {
            return;
        }

        closeConnections();

        IOUtil.closeQuietly(serverChannel);
        IOUtil.closeQuietly(selector);

        joinAcceptThread();

        log.info("HA server stopped, port={}", port);
    }

    private void closeConnections() {
        for (HAConnection connection : connectionPool.getConnectionList()) {
            connection.close();
        }
    }

    private void joinAcceptThread() {
        Thread thread = acceptThread;
        if (null != thread) {
            try {
                thread.join(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * the handshake itself is done by the connection's own thread, the accept loop stays responsive
     */
    private void acceptLoop() {
        while (running.get()) {
            try {
                selector.select(500);
                if (!running.get()) {
                    break;
                }

                Set<SelectionKey> selectedKeys = selector.selectedKeys();
                for (SelectionKey key : selectedKeys) {
                    if (!key.isAcceptable()) {
                        continue;
                    }

                    // one connection failing must not keep the others of this batch from being accepted
                    try {
                        accept();
                    } catch (Exception e) {
                        if (running.get()) {
                            log.error("accept HA connection failed", e);
                        }
                    }
                }
                selectedKeys.clear();
            } catch (Exception e) {
                if (running.get()) {
                    log.error("HA accept loop error", e);
                }
            }
        }
    }

    private void accept() throws Exception {
        SocketChannel socketChannel = serverChannel.accept();
        if (null == socketChannel) {
            return;
        }

        try {
            // a connection accepted from a non-blocking listener is blocking by default,
            // the handshake and the transfer both use it with a selector
            socketChannel.configureBlocking(false);

            DefaultHAConnection connection = new DefaultHAConnection(this, socketChannel, storeConfig);
            connectionPool.addConnection(connection);
            acceptedCount.incrementAndGet();

            log.info("HA server accepted a connection from {}", connection.getClientAddress());
            connection.start();
        } catch (Exception e) {
            IOUtil.closeQuietly(socketChannel);
            throw e;
        }
    }

    /**
     * check a slave's handshake against the shard:
     * - shardId / maxShardingNumber must match, otherwise offsets aren't comparable
     * - a fresh shard on the slave starts from the earliest offset the master still holds
     * - a slave ahead of the master, or behind what the master still holds, is rejected
     */
    public HandshakeResult validate(Handshake handshake) {
        int shardId = handshake.shardId();
        if (shardId < 0 || shardId >= shards.size()) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }
        if (handshake.maxShardingNumber() != maxShardingNumber) {
            return HandshakeResult.reject(HandshakeStatus.SHARDING_MISMATCH);
        }

        HAShard shard = shards.get(shardId);
        long slaveMaxOffset = handshake.slaveMaxOffset();
        if (slaveMaxOffset < 0 || shard.getCodec().shardIdOf(slaveMaxOffset) != shardId) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }

        long masterMinOffset = commitLogStore.getMinOffset(shardId);
        long masterMaxOffset = commitLogStore.getMaxOffset(shardId);

        if (0 == shard.getCodec().decode(slaveMaxOffset)) {
            return new HandshakeResult(HandshakeStatus.OK, masterMinOffset);
        }
        if (slaveMaxOffset > masterMaxOffset) {
            return HandshakeResult.reject(HandshakeStatus.SLAVE_AHEAD);
        }
        if (slaveMaxOffset < masterMinOffset) {
            return HandshakeResult.reject(HandshakeStatus.SLAVE_TOO_FAR_BEHIND);
        }

        return new HandshakeResult(HandshakeStatus.OK, slaveMaxOffset);
    }

    @Override
    public List<HAConnection> getConnectionList() {
        return connectionPool.getConnectionList();
    }

    @Override
    public void wakeupTransfers(int shardId) {
        shards.get(shardId).wakeupTransfers();
    }

    @Override
    public boolean isReplicated(int shardId, long encodedOffset) {
        return shards.get(shardId).isReplicated(encodedOffset);
    }

    public HAShard getShard(int shardId) {
        return shards.get(shardId);
    }

    public int getShardCount() {
        return shards.size();
    }

    public CommitLogStore getStore() {
        return commitLogStore;
    }

    /**
     * a handshake ended with the status, counted for tests and diagnosis
     */
    public void onHandshake(HandshakeStatus status) {
        handshakeOutcomes.get(status).incrementAndGet();
    }

    public void onConnectionClosed(HAConnection connection) {
        connectionPool.removeConnection(connection);
    }

    /**
     * @return how many connections were accepted since start
     */
    public int getAcceptedCount() {
        return acceptedCount.get();
    }

    public int getConnectionCount() {
        return connectionPool.getConnectionCount();
    }

    /**
     * @return how many handshakes ended with the status since start
     */
    public int getHandshakeCount(HandshakeStatus status) {
        return handshakeOutcomes.get(status).get();
    }

    private Map<HandshakeStatus, AtomicInteger> initHandshakeOutcomes() {
        Map<HandshakeStatus, AtomicInteger> result = new EnumMap<>(HandshakeStatus.class);
        for (HandshakeStatus status : HandshakeStatus.values()) {
            result.put(status, new AtomicInteger());
        }

        return result;
    }

    private List<HAShard> initShards(int shardingNumber) {
        List<HAShard> shardList = new ArrayList<>(shardingNumber);

        for (int shardId = 0; shardId < shardingNumber; shardId++) {
            OffsetCodec codec = new OffsetCodec(shardId, maxShardingNumber);
            HAShard shard = new HAShard(shardId, codec);
            shardList.add(shard);
        }

        return shardList;
    }
}
