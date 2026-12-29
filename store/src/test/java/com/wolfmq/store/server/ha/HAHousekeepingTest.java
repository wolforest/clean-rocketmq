package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.store.server.ha.client.DefaultHAClient;
import com.wolfmq.store.server.ha.client.HAClientGroup;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;
import com.wolfmq.store.server.ha.support.Await;
import com.wolfmq.store.server.ha.support.HaCluster;
import com.wolfmq.store.server.ha.support.StorageNode;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * what keeps an idle connection up, and what ends a dead one. Both sides drop a connection
 * on which nothing was heard for haHouseKeepingInterval, heartbeats every haHeartbeatInterval
 * keep a live one: a master that went silent must not leave its slave waiting for ever.
 */
class HAHousekeepingTest {

    /**
     * far shorter than the defaults (5s heartbeat, 20s housekeeping), so that several
     * housekeeping periods fit into a test
     */
    private static final int HEARTBEAT_MS = 200;
    private static final int HOUSEKEEPING_MS = 1_000;

    @TempDir
    Path tmpDir;

    @Test
    void anIdleMasterAndSlaveStayConnectedOnHeartbeats() throws Exception {
        HaCluster cluster = HaCluster.create(tmpDir, "idle", 1, 1, false);
        try {
            heartbeatEvery(cluster.getMaster(), HEARTBEAT_MS);
            heartbeatEvery(cluster.getSlave(), HEARTBEAT_MS);
            cluster.startSlave();
            assertTrue(cluster.awaitAllConnected(10_000), "the slave did not connect");

            // one message, then nothing
            cluster.writeRawAndNotify(0, new byte[] {1, 2, 3});
            assertTrue(cluster.awaitCaughtUp(10_000), "the slave did not catch up");
            int accepted = cluster.getServer().getAcceptedCount();
            int connections = cluster.getClients().getClient(0).getConnectedCount().get();

            // the point of the test is that nothing happens for several housekeeping periods
            Thread.sleep(HOUSEKEEPING_MS * 3L);

            // neither side dropped the connection, so nobody reconnected
            assertEquals(accepted, cluster.getServer().getAcceptedCount(),
                "the master must keep a slave that keeps reporting");
            assertEquals(connections, cluster.getClients().getClient(0).getConnectedCount().get(),
                "the slave must keep a master that keeps sending heartbeats");
            assertEquals(1, cluster.getShardRegistry().getShard(0).getConnectionCount());
            assertEquals(ConnectionState.TRANSFER, cluster.getClients().getClient(0).getConnectionState());

            // and data still flows on the connection that stayed
            cluster.writeRawAndNotify(0, new byte[] {4, 5, 6});
            assertTrue(cluster.awaitCaughtUp(10_000), "the slave did not catch up after the idle time");
        } finally {
            cluster.close();
        }
    }

    @Test
    void aMasterThatWentSilentIsDroppedAndLookedForAgain() throws Exception {
        // a "master" that answers the handshake and never writes a byte after that: how a
        // frozen master, or a connection lost in the network, looks from the slave
        try (SilentMaster silent = new SilentMaster()) {
            StorageNode slave = StorageNode.create(tmpDir, "silent-slave", 1, 1);
            try {
                slave.getStoreConfig().setEnableHA(true);
                slave.getStoreConfig().setGroupNo(1L);
                slave.getStoreConfig().setHaAddress("127.0.0.1:" + silent.getPort());
                slave.getStoreConfig().setHaHeartbeatInterval(HEARTBEAT_MS);
                slave.getStoreConfig().setHaHouseKeepingInterval(HOUSEKEEPING_MS);

                HAClientGroup clients = new HAClientGroup(slave.getStoreConfig(), slave.getCommitLogStore());
                try {
                    clients.start();
                    DefaultHAClient client = clients.getClient(0);

                    // each connection outlives the housekeeping interval only, then it is
                    // dropped and made again
                    assertTrue(Await.until(() -> client.getConnectedCount().get() >= 3, 30_000),
                        "the slave must drop the silent master and connect again, connections="
                            + client.getConnectedCount().get());
                    assertEquals(3, silent.getHandshakes(), "every new connection does a handshake");

                    // nothing reached the shard from a master that never sent data
                    assertEquals(0L, slave.getCommitLogStore().getMaxOffset(0));
                } finally {
                    clients.shutdown();
                }
            } finally {
                slave.close();
            }
        }
    }

    @Test
    void aMalformedMasterAddressIsRetriedAfterTheReconnectDelay() throws Exception {
        StorageNode slave = StorageNode.create(tmpDir, "bad-address", 1, 1);
        try {
            slave.getStoreConfig().setEnableHA(true);
            slave.getStoreConfig().setGroupNo(1L);
            // no port: StoreConfig.haAddress is "host:port"
            slave.getStoreConfig().setHaAddress("not-an-address");

            HAClientGroup clients = new HAClientGroup(slave.getStoreConfig(), slave.getCommitLogStore());
            try {
                clients.start();
                DefaultHAClient client = clients.getClient(0);

                assertTrue(Await.until(() -> null != client.getLastReject(), 10_000),
                    "the client must report why it can't connect");
                int attempts = client.getHandshakeAttempts().get();

                // a bad address is retried like a master that is down: about once a second,
                // not in a tight loop
                Thread.sleep(1_500);
                int retries = client.getHandshakeAttempts().get() - attempts;
                assertTrue(retries <= 3, "retries must wait for the reconnect delay: " + retries
                    + " retries in 1.5s, lastReject=" + client.getLastReject());
                assertEquals(ConnectionState.READY, client.getConnectionState());
            } finally {
                clients.shutdown();
            }
        } finally {
            slave.close();
        }
    }

    private static void heartbeatEvery(StorageNode node, int heartbeatMs) {
        node.getStoreConfig().setHaHeartbeatInterval(heartbeatMs);
        node.getStoreConfig().setHaHouseKeepingInterval(HOUSEKEEPING_MS);
    }
}
