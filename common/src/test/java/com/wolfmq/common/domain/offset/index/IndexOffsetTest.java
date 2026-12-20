package com.wolfmq.common.domain.offset.index;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IndexOffsetTest {

    @Test
    void assignHandsOutOffsetsFromZero() {
        IndexOffset offset = new IndexOffset(1);

        assertEquals(0L, offset.assign());
        assertEquals(1L, offset.assign());
        assertEquals(2L, offset.assign(2));
        assertEquals(4L, offset.getIndexOffset());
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
        assertNull(restored.getCommitOffsets()[0]);
        assertNotNull(restored.getCommitOffsets()[1]);
        assertEquals(100L, restored.getCommitOffsets()[1].get());
        assertNull(restored.getCommitOffsets()[2]);
    }
}
