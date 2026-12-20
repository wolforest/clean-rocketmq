package com.wolfmq.common.domain.offset.consumequeue;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QueueOffsetTest {

    @Test
    void snapshotRoundTripKeepsEmptyShards() {
        QueueOffset offset = new QueueOffset(3);
        offset.updateQueueOffset(42L);
        offset.updateCommitOffset(1, 100L);

        String snapshot = offset.getSnapshot();
        QueueOffset restored = new QueueOffset(3);
        restored.restoreFrom(snapshot);

        assertEquals(42L, restored.getQueueOffset());
        assertNull(restored.getCommitOffsets()[0]);
        assertNotNull(restored.getCommitOffsets()[1]);
        assertEquals(100L, restored.getCommitOffsets()[1].get());
        assertNull(restored.getCommitOffsets()[2]);
    }

    @Test
    void reachesCommitOffsetRequiresStrictlyGreaterOffset() {
        QueueOffset offset = new QueueOffset(2);
        assertTrue(offset.reachesCommitOffset(0, 100L));

        offset.updateCommitOffset(0, 100L);
        assertFalse(offset.reachesCommitOffset(0, 100L));
        assertTrue(offset.reachesCommitOffset(0, 101L));
        assertFalse(offset.reachesCommitOffset(0, 99L));
    }

    @Test
    void assignHandsOutOffsetsFromZero() {
        QueueOffset offset = new QueueOffset(1);

        assertEquals(0L, offset.assign());
        assertEquals(1L, offset.assign());
        assertEquals(2L, offset.assign(2));
        assertEquals(4L, offset.getQueueOffset());
    }
}
