package com.wolfmq.store.server.ha;

import cn.coderule.common.arch.container.ApplicationContext;
import cn.coderule.common.util.net.NetworkUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.server.bootstrap.StoreRegister;
import com.wolfmq.store.server.ha.client.HAClientGroup;
import com.wolfmq.store.server.ha.server.HAServer;
import com.wolfmq.store.server.ha.server.replication.ReplicationCoordinator;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * what HABootstrap wires for a store: a master listens, a slave connects, a store without HA
 * does neither. Every variant registers the write path's hook, EnqueueService looks it up.
 */
class HABootstrapTest {

    private static final long MASTER_ID = 0L;
    private static final long SLAVE_ID = 1L;

    @TempDir
    Path tempDir;

    private final ApplicationContext context = new ApplicationContext();
    private HABootstrap bootstrap;

    @AfterEach
    void tearDown() throws Exception {
        if (null != bootstrap) {
            bootstrap.shutdown();
        }
    }

    @Test
    void aMasterWithHA_GetsAServerToListenForSlaves() throws Exception {
        StoreConfig storeConfig = config(MASTER_ID, true);
        registerAround(storeConfig);

        bootstrap = new HABootstrap(context);
        bootstrap.initialize();
        bootstrap.start();

        HAServer haServer = context.getBean(HAServer.class);
        // the server listens: the OS-picked port it published accepts a connection
        assertTrue(storeConfig.getHaPort() > 0, "the server published the port it listens on");
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", storeConfig.getHaPort()), 5_000);
        }

        bootstrap.shutdown();
        bootstrap = null;
        assertFalse(isRegistered(HAClientGroup.class), "a master doesn't connect to anyone");
        assertTrue(isRegistered(ReplicationCoordinator.class), "the write path's hook is registered");

        // after the shutdown nothing listens on the port any more
        assertThrows(java.io.IOException.class, () -> {
            try (java.net.Socket socket = new java.net.Socket()) {
                socket.connect(new java.net.InetSocketAddress("127.0.0.1", storeConfig.getHaPort()), 5_000);
            }
        }, "the server must be stopped by the bootstrap's shutdown");
        assertNull(haServer.getConnectionList().stream().findFirst().orElse(null),
            "no connection is left");
    }

    @Test
    void aSlaveWithHA_GetsAClientPerShard() throws Exception {
        StoreConfig storeConfig = config(SLAVE_ID, true);
        registerAround(storeConfig);

        bootstrap = new HABootstrap(context);
        bootstrap.initialize();
        bootstrap.start();

        HAClientGroup clients = context.getBean(HAClientGroup.class);
        assertEquals(storeConfig.getCommit().getShardingNumber(), clients.getClients().size(),
            "one connection per commitLog shard");
        for (var client : clients.getClients()) {
            assertEquals(storeConfig.getHaAddress(), client.getMasterHaAddress(),
                "every client aims at the master's HA address from the config");
        }
        assertFalse(isRegistered(HAServer.class), "a slave doesn't listen");
        assertTrue(isRegistered(ReplicationCoordinator.class), "the write path's hook is registered");
    }

    @Test
    void aStoreWithoutHA_OnlyRegistersTheHook() throws Exception {
        registerAround(config(MASTER_ID, false));

        bootstrap = new HABootstrap(context);
        bootstrap.initialize();
        bootstrap.start();

        assertFalse(isRegistered(HAServer.class), "no server without HA");
        assertFalse(isRegistered(HAClientGroup.class), "no clients without HA");

        // the hook is a pass-through: the write path doesn't notice HA is off
        ReplicationCoordinator synchronizer = context.getBean(ReplicationCoordinator.class);
        EnqueueFuture failed = EnqueueFuture.failure();
        assertSame(failed.getFuture(), synchronizer.sync(failed));
    }

    private StoreConfig config(long groupNo, boolean enableHA) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        storeConfig.setGroupNo(groupNo);
        storeConfig.setEnableHA(enableHA);
        storeConfig.setHaAddress("127.0.0.1:1");
        // an OS-picked port keeps tests from fighting over the default one
        storeConfig.setHaPort(NetworkUtil.getUsableLocalPort());
        return storeConfig;
    }

    /**
     * what the bootstraps before HABootstrap put into the context. The commitLog store is a
     * mock: it is only handed on to the server and the clients, which don't read it here.
     */
    private void registerAround(StoreConfig storeConfig) {
        context.register(storeConfig);
        context.register(mock(StoreRegister.class), StoreRegister.class);
        context.register(mock(CommitLogStore.class), CommitLogStore.class, ContextNamespace.API);
    }

    /**
     * getBean() throws for a missing bean, so an absent one is looked up by name
     */
    private boolean isRegistered(Class<?> type) {
        return context.getBeanMap().containsKey(type.getName());
    }
}
