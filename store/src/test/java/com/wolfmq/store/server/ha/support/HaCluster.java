package com.wolfmq.store.server.ha.support;

import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.client.HAClientGroup;
import com.wolfmq.store.server.ha.server.service.ConnectionAcceptor;
import com.wolfmq.store.server.ha.server.DefaultHAServer;
import com.wolfmq.store.server.ha.core.connection.ConnectionPool;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import lombok.Getter;

/**
 * a master and a slave storage node wired with HA, in one JVM. The master's HA server listens
 * on a port the OS picks, the slave learns it the way a real slave does: StoreConfig.haAddress.
 */
public final class HaCluster implements AutoCloseable {

    @Getter
    private final StorageNode master;
    @Getter
    private final StorageNode slave;
    @Getter
    private final DefaultHAServer server;
    @Getter
    private final ShardRegistry shardRegistry;
    /**
     * the handshake verdict and its outcome counting: the server doesn't hold it anymore,
     * the cluster is the tests' observation point
     */
    @Getter
    private final HandshakeService handshakeService;
    @Getter
    private final HAClientGroup clients;

    private boolean slaveStarted;
    private boolean closed;

    /**
     * a server assembled the way HABootstrap assembles one: the shard table and the
     * handshake service are built here and injected. {@code logStore} may be null when
     * the test only exercises the listen port.
     */
    public static DefaultHAServer newServer(StoreConfig storeConfig, CommitLogStore logStore) {
        return newServer(storeConfig, logStore, newRegistry(storeConfig));
    }

    /**
     * the same assembly for a test that keeps using the shard table itself, the way the
     * write path does after ReplicationCoordinator took it directly
     */
    public static DefaultHAServer newServer(StoreConfig storeConfig, CommitLogStore logStore,
                                            ShardRegistry shardRegistry) {
        return newServer(storeConfig, logStore, shardRegistry, new HandshakeService(shardRegistry, logStore));
    }

    /**
     * the assembly with the handshake service handed in, so that a test that checks the
     * handshake outcomes keeps the reference the server no longer holds
     */
    public static DefaultHAServer newServer(StoreConfig storeConfig, CommitLogStore logStore,
                                            ShardRegistry shardRegistry, HandshakeService handshakeService) {
        ConnectionPool connectionPool = new ConnectionPool();
        ConnectionAcceptor connectionFactory = new ConnectionAcceptor(
            storeConfig, connectionPool, handshakeService, shardRegistry, logStore);
        return new DefaultHAServer(storeConfig, connectionPool, connectionFactory);
    }

    public static ShardRegistry newRegistry(StoreConfig storeConfig) {
        return new ShardRegistry(storeConfig.getCommit());
    }

    private HaCluster(StorageNode master, StorageNode slave, DefaultHAServer server,
                      ShardRegistry shardRegistry, HandshakeService handshakeService, HAClientGroup clients) {
        this.master = master;
        this.slave = slave;
        this.server = server;
        this.shardRegistry = shardRegistry;
        this.handshakeService = handshakeService;
        this.clients = clients;
    }

    /**
     * @param startSlave true to connect the slave right away; false to fill the master first
     *                   (a fresh slave), to write without a slave, or to connect it later
     */
    public static HaCluster create(
        java.nio.file.Path tmpDir,
        String name,
        int shardCount,
        int maxShardingNumber,
        boolean startSlave
    ) throws Exception {
        StorageNode master = StorageNode.create(tmpDir, name + "-master", shardCount, maxShardingNumber);
        StorageNode slave = null;
        DefaultHAServer server = null;
        HAClientGroup clients = null;
        try {
            master.getStoreConfig().setHaPort(NetworkUtil.getUsableLocalPort());
            master.getStoreConfig().setEnableHA(true);
            ShardRegistry shardRegistry = newRegistry(master.getStoreConfig());
            HandshakeService handshakeService = new HandshakeService(shardRegistry, master.getCommitLogStore());
            server = newServer(master.getStoreConfig(), master.getCommitLogStore(), shardRegistry, handshakeService);
            server.start();

            slave = StorageNode.create(tmpDir, name + "-slave", shardCount, maxShardingNumber);
            slave.getStoreConfig().setEnableHA(true);
            slave.getStoreConfig().setGroupNo(1L);
            slave.getStoreConfig().setHaAddress("127.0.0.1:" + server.getPort());
            clients = new HAClientGroup(slave.getStoreConfig(), slave.getCommitLogStore());

            HaCluster cluster = new HaCluster(master, slave, server, shardRegistry, handshakeService, clients);
            if (startSlave) {
                cluster.startSlave();
            }
            return cluster;
        } catch (Exception e) {
            if (null != clients) {
                clients.shutdown();
            }
            if (null != server) {
                server.shutdown();
            }
            if (null != slave) {
                slave.close();
            }
            master.close();
            throw e;
        }
    }

    /**
     * the slave connects to the master's HA address it knows
     */
    public void startSlave() throws Exception {
        slaveStarted = true;
        clients.start();
    }

    public void stopSlave() throws Exception {
        clients.shutdown();
    }

    /**
     * append a block to the master's shard and notify its transfer threads,
     * the hook the write path has (ReplicationCoordinator).
     */
    public long writeRawAndNotify(int shardId, byte[] block) {
        long offset = Writer.writeRaw(master, shardId, block);
        shardRegistry.wakeupTransfers(shardId);
        return offset;
    }

    /**
     * wake the transfer threads of a shard, the way the write path does
     */
    public void wakeupTransfers(int shardId) {
        shardRegistry.wakeupTransfers(shardId);
    }

    /**
     * append a block without notifying: the transfer threads pick it up on their next poll
     */
    public long writeRaw(int shardId, byte[] block) {
        return Writer.writeRaw(master, shardId, block);
    }

    /**
     * @return whether every shard of the slave reached the master's max offset
     */
    public boolean isCaughtUp() {
        CommitLogStore masterStore = master.getCommitLogStore();
        CommitLogStore slaveStore = slave.getCommitLogStore();
        for (int shardId = 0; shardId < master.getShardCount(); shardId++) {
            if (masterStore.getMaxOffset(shardId) != slaveStore.getMaxOffset(shardId)) {
                return false;
            }
        }
        return true;
    }

    public boolean awaitCaughtUp(long timeoutMs) throws InterruptedException {
        return Await.until(this::isCaughtUp, timeoutMs);
    }

    public boolean awaitAllConnected(long timeoutMs) throws InterruptedException {
        return Await.until(
            () -> clients.connectedCount() == master.getShardCount(), timeoutMs
        );
    }

    /**
     * stop HA on both nodes and flush both commitLogs, so that the files can be compared
     */
    public void stopAndFlush() throws Exception {
        if (slaveStarted) {
            clients.shutdown();
        }
        server.shutdown();
        master.flushAndStopServices();
        slave.flushAndStopServices();
    }

    @Override
    public void close() throws Exception {
        if (closed) {
            return;
        }
        closed = true;
        if (slaveStarted) {
            clients.shutdown();
        }
        server.shutdown();
        master.close();
        slave.close();
    }
}
