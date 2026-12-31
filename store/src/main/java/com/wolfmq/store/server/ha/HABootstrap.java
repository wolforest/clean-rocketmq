package com.wolfmq.store.server.ha;

import cn.coderule.common.arch.component.Lifecycle;
import cn.coderule.common.arch.container.ApplicationContext;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.bootstrap.StoreRegister;
import com.wolfmq.store.server.ha.client.HAClientGroup;
import com.wolfmq.store.server.ha.core.ClusterService;
import com.wolfmq.store.server.ha.server.service.ConnectionAcceptor;
import com.wolfmq.store.server.ha.server.DefaultHAServer;
import com.wolfmq.store.server.ha.server.HAServer;
import com.wolfmq.store.server.ha.core.connection.ConnectionPool;
import com.wolfmq.store.server.ha.server.replication.ReplicationCoordinator;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * HA of the store: the commitLog is replicated from a master to its slaves.
 * <ul>
 *   <li>a slave holds one connection to the master per commitLog shard</li>
 *   <li>the master listens on a single port (haPort), the shard is told in the handshake</li>
 *   <li>a slave connects to StoreConfig.haAddress: configured statically, or refreshed from
 *       the registry by StoreRegister</li>
 * </ul>
 * With HA off only the registry registration is left, and the write path's hook is a pass-through.
 */
@Slf4j
public class HABootstrap implements Lifecycle {

    private final ApplicationContext context;

    private ClusterService clusterService;
    private HAServer haServer;
    /**
     * the master's shard table: null on a slave or with HA off, which keeps the hook a pass-through
     */
    private ShardRegistry shardRegistry;
    private HAClientGroup haClientGroup;
    private ReplicationCoordinator commitLogSynchronizer;

    public HABootstrap(ApplicationContext context) {
        this.context = context;
    }

    @Override
    public void initialize() throws Exception {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        StoreRegister storeRegister = context.getBean(StoreRegister.class);

        this.clusterService = new ClusterService(storeConfig, storeRegister);

        initServerOrClient(storeConfig);

        // EnqueueService picks it up in start(): the hook of the write path
        this.commitLogSynchronizer = new ReplicationCoordinator(storeConfig, shardRegistry);
        context.register(commitLogSynchronizer);
    }

    @Override
    public void start() throws Exception {
        clusterService.start();

        // a master that can't listen for its slaves must not start
        if (null != haServer) {
            haServer.start();
        }
        if (null != haClientGroup) {
            haClientGroup.start();
        }
    }

    /**
     * replication stops before the store it reads goes down: slave clients, master server,
     * then the write path's hook and the registration.
     * A failing step doesn't keep the others from shutting down.
     */
    @Override
    public void shutdown() throws Exception {
        Exception failure;

        failure = shutdown("HA clients", haClientGroup, null);
        failure = shutdown("HA server", haServer, failure);

        if (null != commitLogSynchronizer) {
            failure = shutdown(ReplicationCoordinator.class.getSimpleName(), commitLogSynchronizer, failure);
        }

        failure = shutdown(ClusterService.class.getSimpleName(), clusterService, failure);

        if (null != failure) {
            throw failure;
        }
    }

    private void initServerOrClient(StoreConfig storeConfig) {
        if (!storeConfig.isEnableHA()) {
            return ;
        }

        CommitLogStore logStore = context.getBean(CommitLogStore.class, ContextNamespace.API);

        if (storeConfig.isMaster()) {
            initServer(storeConfig, logStore);
        } else {
            initClient(storeConfig, logStore);
        }
    }

    /**
     * the master's assembly, each piece built from the previous ones: shard table,
     * handshake verdict, pool, factory, server — registered as {@link HAServer}.
     */
    private void initServer(StoreConfig storeConfig, CommitLogStore logStore) {
        this.shardRegistry = new ShardRegistry(storeConfig.getCommit());
        HandshakeService handshakeService = new HandshakeService(shardRegistry, logStore);

        ConnectionPool connectionPool = new ConnectionPool();
        ConnectionAcceptor connectionFactory = new ConnectionAcceptor(
            storeConfig, connectionPool, handshakeService, shardRegistry, logStore
        );

        this.haServer = new DefaultHAServer(storeConfig, connectionPool, connectionFactory);
        context.register(haServer, HAServer.class);
    }

    /**
     * the slave's assembly: one client per shard of its own store, registered bare.
     */
    private void initClient(StoreConfig storeConfig, CommitLogStore logStore) {
        this.haClientGroup = new HAClientGroup(storeConfig, logStore);
        context.register(haClientGroup);
    }

    private Exception shutdown(String name, Lifecycle component, Exception failure) {
        if (null == component) {
            return failure;
        }

        try {
            component.shutdown();
        } catch (Exception e) {
            log.error("shutdown {} failed", name, e);
            if (null == failure) {
                failure = e;
            }
        }

        return failure;
    }
}
