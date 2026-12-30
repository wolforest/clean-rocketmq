package com.wolfmq.store.server.ha.core.connection;

import java.nio.channels.SocketChannel;

/**
 * master side of one master/slave connection: one slave's link for one commitLog shard.
 * The shard is learned from the slave's handshake, the connection is created already
 * bound to it.
 *
 * <p>two audiences: the shard table and the server read the state (offset, health,
 * lifecycle); the connection's own worker threads — the report reader and the transfer
 * writer — talk to the socket and write the ack back.
 */
public interface HAConnection {
    /** the socket both workers talk to */
    SocketChannel getSocketChannel();

    String getClientAddress();

    ConnectionState getConnectionState();

    /**
     * the commitLog shard the connection serves
     */
    int getShardId();

    /**
     * @return encoded max offset of the shard the slave acknowledged
     */
    long getSlaveAckOffset();

    /**
     * the slave reported its max offset of the shard
     */
    void onSlaveAck(long encodedOffset);

    /** whether close() already ran: the workers stop on it */
    boolean isClosed();

    /**
     * idempotent, may be called from any thread — the workers call it when they end
     */
    void close();
}
