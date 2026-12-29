package com.wolfmq.store.server.ha.client;

import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.store.server.ha.core.connection.ConnectionState;

/**
 * slave side of HA for one commitLog shard: one connection to the master.
 * The master's HA server listens on a single port, the shard is told in the handshake.
 */
public interface HAClient extends Lifecycle {
    /**
     * the commitLog shard the client receives
     */
    int getShardId();

    /**
     * READY between two attempts, TRANSFER while the shard is being received
     */
    ConnectionState getConnectionState();

    /**
     * "host:port" of the master's HA server, StoreConfig.haAddress
     */
    String getMasterHaAddress();

    /**
     * don't wait for the next reconnect delay: look for the master right away
     */
    void wakeup();
}
