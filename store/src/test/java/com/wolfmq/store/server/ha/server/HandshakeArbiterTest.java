package com.wolfmq.store.server.ha.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeResult;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import com.wolfmq.store.server.ha.server.shard.ShardRegistry;
import com.wolfmq.store.server.ha.server.service.HandshakeArbiter;
import org.junit.jupiter.api.Test;

/**
 * the verdict table of HandshakeArbiter.validate, six branches without a socket anywhere;
 * the full-chain behaviour is HAServerHandshakeTest's job
 */
class HandshakeArbiterTest {

    private static final int SHARD_COUNT = 4;
    private static final int MAX_SHARDING = 8;

    private final ShardRegistry registry = registry();
    private final CommitLogStore store = mock(CommitLogStore.class);
    private final HandshakeArbiter service = new HandshakeArbiter(registry, store);

    @Test
    void aShardTheTableDoesNotHaveIsRejected() {
        assertStatus(HandshakeStatus.INVALID_SHARD, new Handshake(-1, MAX_SHARDING, 0));
        assertStatus(HandshakeStatus.INVALID_SHARD, new Handshake(SHARD_COUNT, MAX_SHARDING, 0));
        assertStatus(HandshakeStatus.INVALID_SHARD, new Handshake(1, MAX_SHARDING, -5));
    }

    @Test
    void anOffsetCarryingAnOtherShardIsRejected() {
        // the handshake asks for shard 1 but the reported offset was encoded by shard 2
        assertStatus(HandshakeStatus.INVALID_SHARD, new Handshake(1, MAX_SHARDING, coded(2, 10)));
    }

    @Test
    void aSlaveEncodingOffsetsDifferentlyIsRejected() {
        assertStatus(HandshakeStatus.SHARDING_MISMATCH, new Handshake(0, MAX_SHARDING - 1, 0));
    }

    @Test
    void aFreshSlaveStartsWhereTheMasterStillHolds() {
        when(store.getMinOffset(1)).thenReturn(coded(1, 80));
        when(store.getMaxOffset(1)).thenReturn(coded(1, 100));

        HandshakeResult result = service.validate(new Handshake(1, MAX_SHARDING, coded(1, 0)));

        assertEquals(HandshakeStatus.OK, result.status());
        assertEquals(coded(1, 80), result.startOffset(), "an empty shard catches up from the master's min");
    }

    @Test
    void aSlaveAheadOfTheMasterIsRejected() {
        when(store.getMinOffset(1)).thenReturn(coded(1, 80));
        when(store.getMaxOffset(1)).thenReturn(coded(1, 100));

        assertStatus(HandshakeStatus.SLAVE_AHEAD, new Handshake(1, MAX_SHARDING, coded(1, 120)));
    }

    @Test
    void aSlaveBehindWhatTheMasterStillHoldsIsRejected() {
        when(store.getMinOffset(1)).thenReturn(coded(1, 80));
        when(store.getMaxOffset(1)).thenReturn(coded(1, 100));

        assertStatus(HandshakeStatus.SLAVE_TOO_FAR_BEHIND, new Handshake(1, MAX_SHARDING, coded(1, 50)));
    }

    @Test
    void aSlaveInsideTheHeldRangeResumesAtItsOwnFrontier() {
        when(store.getMinOffset(1)).thenReturn(coded(1, 80));
        when(store.getMaxOffset(1)).thenReturn(coded(1, 100));

        HandshakeResult result = service.validate(new Handshake(1, MAX_SHARDING, coded(1, 90)));

        assertEquals(HandshakeStatus.OK, result.status());
        assertEquals(coded(1, 90), result.startOffset(), "the transfer continues right behind the slave");
    }

    @Test
    void outcomesStartAtZeroAndCountEveryRecord() {
        for (HandshakeStatus status : HandshakeStatus.values()) {
            assertEquals(0, service.getCount(status));
        }

        service.record(HandshakeStatus.OK);
        service.record(HandshakeStatus.OK);
        service.record(HandshakeStatus.SLAVE_AHEAD);

        assertEquals(2, service.getCount(HandshakeStatus.OK));
        assertEquals(1, service.getCount(HandshakeStatus.SLAVE_AHEAD));
        assertEquals(0, service.getCount(HandshakeStatus.SHARDING_MISMATCH));
    }

    @Test
    void ackCarriesTheMastersHeldRangeOfTheShard() {
        when(store.getMinOffset(1)).thenReturn(coded(1, 80));
        when(store.getMaxOffset(1)).thenReturn(coded(1, 100));

        Handshake handshake = new Handshake(1, MAX_SHARDING, coded(1, 120));
        HandshakeResult result = service.validate(handshake);
        HandshakeAck ack = service.buildAck(handshake, result);

        assertEquals(HandshakeStatus.SLAVE_AHEAD, ack.status());
        assertEquals(1, ack.shardId());
        assertEquals(coded(1, 80), ack.masterMinOffset());
        assertEquals(coded(1, 100), ack.masterMaxOffset());
        assertEquals(MAX_SHARDING, ack.maxShardingNumber());
    }

    @Test
    void ackForAnUnknownHandshakeAnswersMinusOne() {
        HandshakeResult result = HandshakeResult.reject(HandshakeStatus.INVALID_HANDSHAKE);
        HandshakeAck ack = service.buildAck(null, result);

        assertEquals(HandshakeStatus.INVALID_HANDSHAKE, ack.status());
        assertEquals(-1, ack.shardId());
        assertEquals(-1, ack.masterMinOffset());
        assertEquals(-1, ack.masterMaxOffset());
        assertEquals(MAX_SHARDING, ack.maxShardingNumber());
    }

    private static ShardRegistry registry() {
        CommitConfig commitConfig = new CommitConfig();
        commitConfig.setShardingNumber(SHARD_COUNT);
        commitConfig.setMaxShardingNumber(MAX_SHARDING);
        return new ShardRegistry(commitConfig);
    }

    private long coded(int shardId, long offset) {
        return registry.getShard(shardId).getCodec().encode(offset);
    }

    private void assertStatus(HandshakeStatus expected, Handshake handshake) {
        assertEquals(expected, service.validate(handshake).status(), "handshake: " + handshake);
    }
}
