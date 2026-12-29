package com.wolfmq.store.server.ha.server.service;

import java.nio.channels.SocketChannel;

/**
 * a socket that {@link AcceptService} has accepted and set non-blocking, ready for the
 * connection machinery; a failure here closes the socket again
 */
public interface AcceptHandler {
    void handle(SocketChannel socketChannel) throws Exception;
}
