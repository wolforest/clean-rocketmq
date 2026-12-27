package com.wolfmq.store.server.ha.core.connection;

public enum ConnectionState {
    /**
     * Ready to start connection.
     */
    READY,
    /**
     * CommitLog consistency checking.
     */
    HANDSHAKE,
    /**
     * Synchronizing data.
     */
    TRANSFER,
    /**
     * Temporarily stop transferring.
     */
    SUSPEND,
    /**
     * Connection shutdown.
     */
    SHUTDOWN,
}
