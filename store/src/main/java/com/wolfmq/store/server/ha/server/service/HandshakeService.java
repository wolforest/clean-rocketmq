package com.wolfmq.store.server.ha.server.service;

import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeResult;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.shard.HAShard;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * the master's handshake verdict: it checks a slave's reported position against the shard
 * table, and counts how every handshake ended.
 */
public class HandshakeService {

    private final ShardRegistry shardRegistry;
    private final CommitLogStore commitLogStore;
    private final Map<HandshakeStatus, AtomicInteger> outcomes;

    public HandshakeService(ShardRegistry shardRegistry, CommitLogStore commitLogStore) {
        this.shardRegistry = shardRegistry;
        this.commitLogStore = commitLogStore;
        this.outcomes = initOutcomes();
    }

    /**
     * check a slave's handshake against the shard:
     * - shardId / maxShardingNumber must match, otherwise offsets aren't comparable
     * - a fresh shard on the slave starts from the earliest offset the master still holds
     * - a slave ahead of the master, or behind what the master still holds, is rejected
     */
    public HandshakeResult validate(Handshake handshake) {
        int shardId = handshake.shardId();
        if (shardId < 0 || shardId >= shardRegistry.getShardCount()) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }
        if (handshake.maxShardingNumber() != shardRegistry.getMaxShardingNumber()) {
            return HandshakeResult.reject(HandshakeStatus.SHARDING_MISMATCH);
        }

        HAShard shard = shardRegistry.getShard(shardId);
        long slaveMaxOffset = handshake.slaveMaxOffset();
        if (slaveMaxOffset < 0 || shard.getCodec().shardIdOf(slaveMaxOffset) != shardId) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }

        long masterMinOffset = commitLogStore.getMinOffset(shardId);
        long masterMaxOffset = commitLogStore.getMaxOffset(shardId);

        if (0 == shard.getCodec().decode(slaveMaxOffset)) {
            return new HandshakeResult(HandshakeStatus.OK, masterMinOffset);
        }
        if (slaveMaxOffset > masterMaxOffset) {
            return HandshakeResult.reject(HandshakeStatus.SLAVE_AHEAD);
        }
        if (slaveMaxOffset < masterMinOffset) {
            return HandshakeResult.reject(HandshakeStatus.SLAVE_TOO_FAR_BEHIND);
        }

        return new HandshakeResult(HandshakeStatus.OK, slaveMaxOffset);
    }

    /**
     * the ack carries the master's held range of the shard, so that a rejected slave can
     * tell what went wrong; a handshake without a known shard answers with -1
     */
    public HandshakeAck buildAck(Handshake handshake, HandshakeResult result) {
        int shardId = null == handshake ? -1 : handshake.shardId();
        boolean knownShard = null != handshake && shardId >= 0 && shardId < shardRegistry.getShardCount();
        return new HandshakeAck(
            result.status(),
            shardId,
            knownShard ? commitLogStore.getMinOffset(shardId) : -1,
            knownShard ? commitLogStore.getMaxOffset(shardId) : -1,
            shardRegistry.getMaxShardingNumber()
        );
    }

    /**
     * a handshake ended with the status, counted for tests and diagnosis
     */
    public void record(HandshakeStatus status) {
        outcomes.get(status).incrementAndGet();
    }

    /**
     * @return how many handshakes ended with the status since the server started
     */
    public int getCount(HandshakeStatus status) {
        return outcomes.get(status).get();
    }

    private Map<HandshakeStatus, AtomicInteger> initOutcomes() {
        Map<HandshakeStatus, AtomicInteger> result = new EnumMap<>(HandshakeStatus.class);
        for (HandshakeStatus status : HandshakeStatus.values()) {
            result.put(status, new AtomicInteger());
        }

        return result;
    }
}
