package com.wolfmq.store.server.ha.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.service.HandshakeService;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HandshakeProbe;
import com.wolfmq.store.server.ha.support.HaCluster;
import org.junit.jupiter.api.Test;

/**
 * the master's listen port: one for every shard, and a port that can't be bound stops the master
 * from starting.
 */
class DefaultHAServerTest {

    @Test
    void publishesThePortTheOsPicked() throws Exception {
        StoreConfig storeConfig = new StoreConfig();
        storeConfig.setHaPort(0);
        DefaultHAServer server = HaCluster.newServer(storeConfig, null);
        try {
            server.start();

            assertNotEquals(0, server.getPort());
            assertEquals(server.getPort(), storeConfig.getHaPort(),
                "the registry registration reads the port from the config");

            // something can connect: the connection is assembled only after a valid handshake,
            // so the probe speaks the protocol before the count is expected
            HandshakeProbe.send(server.getPort(),
                new Handshake(0, storeConfig.getCommit().getMaxShardingNumber(), 0L));
            assertTrue(Await.until(() -> server.getConnectionCount() == 1, 5_000),
                "the connection is pooled on accept, count=" + server.getConnectionCount());
        } finally {
            server.shutdown();
        }
    }

    @Test
    void startIsIdempotent() throws Exception {
        StoreConfig storeConfig = new StoreConfig();
        storeConfig.setHaPort(0);
        DefaultHAServer server = HaCluster.newServer(storeConfig, null);
        try {
            server.start();
            int port = server.getPort();
            server.start();
            assertEquals(port, server.getPort(), "a second start doesn't bind a second port");
        } finally {
            server.shutdown();
        }
    }

    @Test
    void aTakenPortStopsTheMasterFromStarting() throws Exception {
        StoreConfig storeConfig = new StoreConfig();
        DefaultHAServer first = null;
        DefaultHAServer second = null;
        try {
            // a master that is already listening with SO_REUSEADDR set, the way a real one is
            storeConfig.setHaPort(0);
            first = HaCluster.newServer(storeConfig, null);
            first.start();

            StoreConfig secondConfig = new StoreConfig();
            secondConfig.setHaPort(first.getPort());
            second = HaCluster.newServer(secondConfig, null);

            // a second master on the same port must not start silently: its slaves would
            // land on either master. SO_REUSEADDR alone lets it through on some systems
            assertThrows(java.net.BindException.class, second::start);
            assertEquals(0, second.getAcceptedCount());
        } finally {
            if (null != second) {
                second.shutdown();
            }
            if (null != first) {
                first.shutdown();
            }
        }
    }

    @Test
    void aFailedStartLeavesTheServerStoppedSoItCanStartAgain() throws Exception {
        // after a failed start nothing is half-initialised: the same server starts on another port
        StoreConfig storeConfig = new StoreConfig();
        storeConfig.setHaPort(0);
        DefaultHAServer blocker = HaCluster.newServer(storeConfig, null);
        DefaultHAServer server = null;
        try {
            blocker.start();

            StoreConfig config = new StoreConfig();
            config.setHaPort(blocker.getPort());
            server = HaCluster.newServer(config, null);
            assertThrows(java.net.BindException.class, server::start);

            config.setHaPort(0);
            server.start();
            assertNotEquals(blocker.getPort(), server.getPort(), "the server starts on a free port");
        } finally {
            if (null != server) {
                server.shutdown();
            }
            blocker.shutdown();
        }
    }

    @Test
    void shutdownBeforeStartDoesNothing() {
        StoreConfig storeConfig = new StoreConfig();
        storeConfig.setHaPort(0);
        DefaultHAServer server = HaCluster.newServer(storeConfig, null);

        server.shutdown();

        assertEquals(0, server.getAcceptedCount());
    }

    @Test
    void handshakeStatusesStartAtZero() {
        StoreConfig storeConfig = new StoreConfig();
        storeConfig.setHaPort(0);
        DefaultHAServer server = HaCluster.newServer(storeConfig, null);
        HandshakeService handshakeService = new HandshakeService(HaCluster.newRegistry(storeConfig), null);

        for (HandshakeStatus status : HandshakeStatus.values()) {
            assertEquals(0, handshakeService.getCount(status));
        }
        assertEquals(0, server.getAcceptedCount());
    }
}
