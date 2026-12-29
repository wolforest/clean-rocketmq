package com.wolfmq.store.server.ha.protocol;

import java.nio.ByteBuffer;

/**
 * the frames of one master/slave connection, and their encoding: {@link Handshake},
 * {@link HandshakeAck} and the transfer header. A connection belongs to exactly one commitLog shard,
 * which is told by the slave in the handshake. Every offset on the wire is an encoded commit offset
 * (position * maxShardingNumber + shardId), the same form CommitLogStore.getMaxOffset(shardId) returns.
 * slave -> master:
 * <pre>
 *   handshake       magic(4) | version(2) | shardId(4) | maxShardingNumber(4) | slaveMaxOffset(8)
 *   report          slaveMaxOffset(8)            (repeated, same as RocketMQ REPORT_HEADER)
 *
 * master -> slave:
 *   handshake ack   magic(4) | version(2) | status(2) | shardId(4)
 *                  | masterMinOffset(8) | masterMaxOffset(8) | maxShardingNumber(4)
 *   transfer        startOffset(8) | bodySize(4) | body[bodySize]   (bodySize 0 = heartbeat)
 *                   the encoded offset the body starts from
 * </pre>
 */
public final class HAProtocol {

    /**
     * 'WOLF'
     */
    public static final int MAGIC = 0x574F4C46;
    public static final short VERSION = 1;

    public static final int HANDSHAKE_SIZE = 4 + 2 + 4 + 4 + 8;
    public static final int HANDSHAKE_ACK_SIZE = 4 + 2 + 2 + 4 + 8 + 8 + 4;
    public static final int REPORT_SIZE = 8;
    public static final int TRANSFER_HEADER_SIZE = 8 + 4;

    /**
     * the handshake must be done within this time on both sides, or the connection is dropped
     */
    public static final int HANDSHAKE_TIMEOUT_MS = 3_000;

    private HAProtocol() {
    }

    public static ByteBuffer encodeHandshake(Handshake handshake) {
        return ByteBuffer.allocate(HANDSHAKE_SIZE)
            .putInt(MAGIC)
            .putShort(VERSION)
            .putInt(handshake.shardId())
            .putInt(handshake.maxShardingNumber())
            .putLong(handshake.slaveMaxOffset())
            .flip();
    }

    /**
     * @return null if the frame is not a handshake of a known version
     */
    public static Handshake decodeHandshake(ByteBuffer frame) {
        if (frame.remaining() != HANDSHAKE_SIZE) {
            return null;
        }
        frame.mark();
        if (frame.getInt() != MAGIC || frame.getShort() != VERSION) {
            frame.reset();
            return null;
        }
        Handshake handshake = new Handshake(frame.getInt(), frame.getInt(), frame.getLong());
        frame.reset();
        return handshake;
    }

    public static ByteBuffer encodeHandshakeAck(HandshakeAck ack) {
        return ByteBuffer.allocate(HANDSHAKE_ACK_SIZE)
            .putInt(MAGIC)
            .putShort(VERSION)
            .putShort(ack.status().code())
            .putInt(ack.shardId())
            .putLong(ack.masterMinOffset())
            .putLong(ack.masterMaxOffset())
            .putInt(ack.maxShardingNumber())
            .flip();
    }

    /**
     * @return null if the frame is not a handshake ack of a known version
     */
    public static HandshakeAck decodeHandshakeAck(ByteBuffer frame) {
        if (frame.remaining() != HANDSHAKE_ACK_SIZE) {
            return null;
        }
        frame.mark();
        if (frame.getInt() != MAGIC || frame.getShort() != VERSION) {
            frame.reset();
            return null;
        }
        HandshakeAck ack = new HandshakeAck(
            HandshakeStatus.of(frame.getShort()),
            frame.getInt(),
            frame.getLong(),
            frame.getLong(),
            frame.getInt()
        );
        frame.reset();
        return ack;
    }
}
