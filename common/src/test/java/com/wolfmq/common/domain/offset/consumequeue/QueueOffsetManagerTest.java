package com.wolfmq.common.domain.offset.consumequeue;

import com.wolfmq.common.domain.offset.checkpoint.store.CheckpointStore;
import com.wolfmq.common.domain.offset.utils.KeyUtils;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueueOffsetManagerTest {

    @Test
    void initializeRestoresSnapshotsWithoutPreRegisteredQueues() throws Exception {
        CheckpointStore checkpoint = mock(CheckpointStore.class);
        String key = KeyUtils.buildQueueKey("topic", 0);
        // the snapshot holds the exclusive offset, the counter is restored to 7
        when(checkpoint.getQueueSnapshotMap()).thenReturn(Map.of(key, "8,100,"));

        QueueOffsetManager manager = new QueueOffsetManager(checkpoint, 2);
        manager.initialize();

        assertEquals(7L, manager.getQueueOffset("topic", 0));
        assertFalse(manager.reachesCommitOffset("topic", 0, 0, 100L));
        assertTrue(manager.reachesCommitOffset("topic", 0, 0, 101L));
        assertTrue(manager.reachesCommitOffset("topic", 0, 1, 1L));
    }

    @Test
    void getMinCommitOffsetsReturnsNullForMissingShards() {
        CheckpointStore checkpoint = mock(CheckpointStore.class);
        when(checkpoint.getQueueSnapshotMap()).thenReturn(Map.of());
        QueueOffsetManager manager = new QueueOffsetManager(checkpoint, 3);

        manager.updateCommitOffset("topicA", 0, 0, 100L);
        manager.updateCommitOffset("topicB", 0, 0, 80L);
        manager.updateCommitOffset("topicA", 0, 2, 200L);

        Long[] minimums = manager.getMinCommitOffsets();
        assertEquals(3, minimums.length);
        assertEquals(80L, minimums[0]);
        assertNull(minimums[1]);
        assertEquals(200L, minimums[2]);
    }
}
