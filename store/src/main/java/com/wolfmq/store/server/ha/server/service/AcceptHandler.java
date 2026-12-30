package com.wolfmq.store.server.ha.server.service;

import java.nio.channels.SocketChannel;

/**
 * a socket that {@link AcceptService} has accepted and set non-blocking, ready for the
 * connection machinery; a failure here closes the socket again
 */
public interface AcceptHandler {
    void handle(SocketChannel socketChannel) throws Exception;

    /**
     * the handshake session succeeded: the outcome carries the shard, the slave's offset
     * and the transfer start — the handler assembles the connection from it
     */
    void onHandshakeSucceeded(SocketChannel socketChannel, HandshakeReceipt outcome);
}
