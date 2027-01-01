package com.wolfmq.store.server.ha.server.service;

import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeResult;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * the master's handshake verdict: it checks a slave's reported position against the shard
 * table, and counts how every handshake ended.
 */
public class HandshakeArbiter {

    private final ShardRegistry shardRegistry;
    private final CommitLogStore commitLogStore;
    private final Map<HandshakeStatus, AtomicInteger> receipts;

    public HandshakeArbiter(ShardRegistry shardRegistry, CommitLogStore commitLogStore) {
        this.shardRegistry = shardRegistry;
        this.commitLogStore = commitLogStore;
        this.receipts = initReceipts();
    }

    /**
     * check a slave's handshake against the shard:
     * - shardId / maxShardingNumber must match, otherwise offsets aren't comparable
     * - a fresh shard on the slave starts from the earliest offset the master still holds
     * - a slave ahead of the master, or behind what the master still holds, is rejected
     */
    public HandshakeResult validate(Handshake handshake) {
        int shardId = handshake.shardId();
        long slaveMaxOffset = handshake.slaveMaxOffset();

        HandshakeResult invalid = rejectIfInvalid(handshake, shardId, slaveMaxOffset);
        if (null != invalid) {
            return invalid;
        }

        long masterMinOffset = commitLogStore.getMinOffset(shardId);
        long masterMaxOffset = commitLogStore.getMaxOffset(shardId);

        if (isFreshShard(shardId, slaveMaxOffset)) {
            return new HandshakeResult(HandshakeStatus.OK, masterMinOffset);
        }

        return judgePosition(slaveMaxOffset, masterMinOffset, masterMaxOffset);
    }

    /**
     * the structural checks, in verdict order: the shard must exist, both sides must
     * encode offsets the same way, and the reported offset must belong to the claimed
     * shard.
     *
     * @return the rejection, or null when the structure is sound
     */
    private HandshakeResult rejectIfInvalid(Handshake handshake, int shardId, long slaveMaxOffset) {
        if (shardId < 0 || shardId >= shardRegistry.getShardCount()) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }

        if (handshake.maxShardingNumber() != shardRegistry.getMaxShardingNumber()) {
            return HandshakeResult.reject(HandshakeStatus.SHARDING_MISMATCH);
        }

        // the negative check comes first: shardIdOf rejects negative offsets with an exception
        if (slaveMaxOffset < 0) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }

        int offsetShardId = shardRegistry.getShard(shardId)
            .shardIdOf(slaveMaxOffset);

        if (offsetShardId != shardId) {
            return HandshakeResult.reject(HandshakeStatus.INVALID_SHARD);
        }

        return null;
    }

    /**
     * a fresh shard holds nothing on the slave: its reported position decodes to physical
     * offset zero
     */
    private boolean isFreshShard(int shardId, long slaveMaxOffset) {
        return 0 == shardRegistry.getShard(shardId).getCodec().decode(slaveMaxOffset);
    }

    /**
     * a non-fresh slave is judged against the range the master still holds
     */
    private HandshakeResult judgePosition(long slaveMaxOffset, long masterMinOffset, long masterMaxOffset) {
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

        long masterMinOffset = knownShard ? commitLogStore.getMinOffset(shardId) : -1;
        long masterMaxOffset = knownShard ? commitLogStore.getMaxOffset(shardId) : -1;
        return new HandshakeAck(
            result.status(),
            shardId,
            masterMinOffset,
            masterMaxOffset,
            shardRegistry.getMaxShardingNumber()
        );
    }

    /**
     * a handshake ended with the status, counted for tests and diagnosis
     */
    public void record(HandshakeStatus status) {
        receipts.get(status).incrementAndGet();
    }

    /**
     * @return how many handshakes ended with the status since the server started
     */
    public int getCount(HandshakeStatus status) {
        return receipts.get(status).get();
    }

    private Map<HandshakeStatus, AtomicInteger> initReceipts() {
        Map<HandshakeStatus, AtomicInteger> result = new EnumMap<>(HandshakeStatus.class);
        for (HandshakeStatus status : HandshakeStatus.values()) {
            result.put(status, new AtomicInteger());
        }

        return result;
    }
}
