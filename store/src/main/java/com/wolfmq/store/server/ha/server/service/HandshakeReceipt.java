package com.wolfmq.store.server.ha.server.service;

import com.wolfmq.store.server.ha.server.shard.HAShard;

/**
 * what a successful handshake produced: the shard the connection belongs to, the offset
 * the slave already holds, and where the replication starts.
 */
public record HandshakeReceipt(
    HAShard shard,
    long slaveAckOffset,
    long startOffset
) {}
