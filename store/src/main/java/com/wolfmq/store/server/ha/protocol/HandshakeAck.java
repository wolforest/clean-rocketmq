package com.wolfmq.store.server.ha.protocol;

/**
 * the master's answer to a {@link Handshake}, master -> slave. It is sent whatever the outcome,
 * so that a rejected slave fails with a reason instead of timing out.
 *
 * @param status            OK, or the reason why the slave is rejected
 * @param shardId           the shard of the handshake
 * @param masterMinOffset   earliest encoded offset the master still holds of the shard
 * @param masterMaxOffset   encoded max offset of the shard on the master
 * @param maxShardingNumber how the master encodes offsets
 */
public record HandshakeAck(
    HandshakeStatus status,
    int shardId,
    long masterMinOffset,
    long masterMaxOffset,
    int maxShardingNumber
) {
}
