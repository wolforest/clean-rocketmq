package com.wolfmq.store.server.ha.protocol;

/**
 * the first frame of a connection, slave -> master. A connection belongs to exactly one commitLog
 * shard, and this is what says which one: the master's HA server listens on a single port.
 *
 * @param shardId           the shard the slave wants to receive
 * @param maxShardingNumber how the slave encodes offsets, it must match the master's
 * @param slaveMaxOffset    encoded max offset of the shard on the slave
 */
public record Handshake(
    int shardId,
    int maxShardingNumber,
    long slaveMaxOffset) { }
