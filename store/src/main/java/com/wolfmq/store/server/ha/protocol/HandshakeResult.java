package com.wolfmq.store.server.ha.protocol;

/**
 * outcome of a handshake on the master: the status it answers with, and the offset it starts
 * replicating the shard from.
 *
 * <p>it lives with the protocol types but is not itself a frame: the master sends the status in a
 * {@link HandshakeAck} and keeps startOffset for itself, as the cursor the first transfer header
 * is built from.
 *
 * @param status      OK, or the reason why the slave is rejected
 * @param startOffset encoded offset the master starts to transfer from, -1 when status is not OK
 */
public record HandshakeResult(HandshakeStatus status, long startOffset) {

    public static HandshakeResult reject(HandshakeStatus status) {
        return new HandshakeResult(status, -1);
    }
}
