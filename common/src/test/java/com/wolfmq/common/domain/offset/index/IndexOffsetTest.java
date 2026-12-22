package com.wolfmq.common.domain.offset.index;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IndexOffsetTest {

    @Test
    void assignIsReadOnlyAndAdvanceMovesTheCounter() {
        IndexOffset offset = new IndexOffset(1);

        assertEquals(0L, offset.assign());
        assertEquals(0L, offset.assign());
        assertEquals(-1L, offset.getIndexOffset());

        assertEquals(3L, offset.advance(3L));
        assertEquals(4L, offset.assign());
        assertEquals(3L, offset.advance(2L));
        assertEquals(3L, offset.getIndexOffset());
    }

    @Test
    void snapshotRoundTripKeepsEmptyShards() {
        IndexOffset offset = new IndexOffset(3);
        offset.updateIndexOffset(42L);
        offset.updateCommitOffset(1, 100L);

        String snapshot = offset.getSnapshot();
        IndexOffset restored = new IndexOffset(3);
        restored.restoreFrom(snapshot);

        assertEquals(42L, restored.getIndexOffset());
        assertEquals(-1L, restored.getCommitOffsets()[0].get());
        assertEquals(100L, restored.getCommitOffsets()[1].get());
        assertEquals(-1L, restored.getCommitOffsets()[2].get());
    }
}
