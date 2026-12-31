package com.wolfmq.store.server.ha.client.service;

import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import java.nio.channels.SocketChannel;

/**
 * the outcome of one negotiation with the master: on success the connected channel plus what
 * both sides reported, on failure a ticket without a channel — every reason was already
 * recorded (lastReject) by the {@link HandshakeInitiator} that produced it.
 */
public record HandshakeTicket(
    SocketChannel channel,
    String address,
    long slaveMaxOffset,
    HandshakeAck ack
) {

    static HandshakeTicket accepted(SocketChannel channel, String address, long slaveMaxOffset, HandshakeAck ack) {
        return new HandshakeTicket(channel, address, slaveMaxOffset, ack);
    }

    static HandshakeTicket rejected() {
        return new HandshakeTicket(null, null, -1L, null);
    }

    public boolean accepted() {
        return null != channel;
    }
}
