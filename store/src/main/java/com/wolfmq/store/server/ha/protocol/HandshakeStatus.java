package com.wolfmq.store.server.ha.protocol;

/**
 * outcome of a handshake, answered to the slave in the {@link HandshakeAck}. A rejected slave is
 * told the reason and closes its connection: nothing on either side is repaired automatically.
 */
public enum HandshakeStatus {
    OK(0),
    INVALID_HANDSHAKE(1),
    INVALID_SHARD(2),
    SHARDING_MISMATCH(3),
    SLAVE_AHEAD(4),
    SLAVE_TOO_FAR_BEHIND(5);

    private final short code;

    HandshakeStatus(int code) {
        this.code = (short) code;
    }

    public short code() {
        return code;
    }

    /**
     * a code this version doesn't know is not a handshake it can act on
     */
    public static HandshakeStatus of(short code) {
        for (HandshakeStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return INVALID_HANDSHAKE;
    }
}
