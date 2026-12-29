package com.wolfmq.store.server.ha.core.connection;

import java.nio.channels.SocketChannel;

/**
 * master side of one master/slave connection: one slave's link for one commitLog shard.
 * The shard is learned from the slave's handshake, the connection is bound to it after start().
 */
public interface HAConnection {
    SocketChannel getSocketChannel();

    String getClientAddress();

    ConnectionState getConnectionState();

    /**
     * the commitLog shard the connection serves, -1 until the handshake is done
     */
    int getShardId();

    /**
     * @return encoded max offset of the shard the slave acknowledged, -1 until the handshake is done
     */
    long getSlaveAckOffset();

    /**
     * whether the slave is not too far behind the master (StoreConfig.maxSlaveGap)
     */
    boolean isSlaveHealthy(long masterOffset);

    /**
     * the shard got new data: don't let the transfer thread wait for its next poll
     */
    void wakeupTransfer();

    void start() throws Exception;

    /**
     * idempotent, may be called from any thread
     */
    void close();
}
