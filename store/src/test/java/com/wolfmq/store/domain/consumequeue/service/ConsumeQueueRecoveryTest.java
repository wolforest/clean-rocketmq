package com.wolfmq.store.domain.consumequeue.service;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.domain.consumequeue.file.FileConsumeQueue;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.consumequeue.file.ConsumeQueueRecovery;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class ConsumeQueueRecoveryTest {

    private ConsumeQueueConfig config;
    private QueueProgress queueProgress;
    private OffsetCodec offsetCodec;
    private ConsumeQueueRecovery recovery;

    @BeforeEach
    void setUp() {
        config = new ConsumeQueueConfig();
        queueProgress = mock(QueueProgress.class);
        offsetCodec = mock(OffsetCodec.class);
        recovery = new ConsumeQueueRecovery(config, queueProgress);
    }

    @Test
    void testRegisterAddsQueue() {
        FileConsumeQueue queue = mock(FileConsumeQueue.class);
        assertDoesNotThrow(() -> recovery.register(queue));
    }

    @Test
    void testRecoverWithEmptyQueueSet() {
        assertDoesNotThrow(() -> recovery.recover());
    }

    @Test
    void testRegisterMultipleQueues() {
        FileConsumeQueue queue1 = mock(FileConsumeQueue.class);
        FileConsumeQueue queue2 = mock(FileConsumeQueue.class);
        assertDoesNotThrow(() -> recovery.register(queue1));
        assertDoesNotThrow(() -> recovery.register(queue2));
    }

    @Test
    void testRecoverContinuesWhenOneQueueFails(@TempDir Path tmpDir) {
        FileConsumeQueue broken = mock(FileConsumeQueue.class);
        when(broken.getMappedFileQueue()).thenThrow(new IllegalStateException("broken"));

        FileConsumeQueue healthy = restartWithOneUnit(tmpDir);

        recovery.register(broken);
        recovery.register(healthy);

        assertDoesNotThrow(recovery::recover);

        assertEquals(0, healthy.getMinOffset());
        assertEquals(1, healthy.getMaxOffset());
        // the scan writes the last written index back: one unit on disk is index 0
        verify(queueProgress).updateQueueOffset("HealthyTopic", 0, 0L);
        assertEquals(20, healthy.getMappedFileQueue().getFlushPosition());
        verify(broken).getMappedFileQueue();

        healthy.getMappedFileQueue().shutdown(0);
    }

    /**
     * a queue with one unit written, then reopened the way a restart does:
     * the loader publishes the file as full, so the zero tail behind the written
     * unit is readable and the recovery can find where the data ends.
     * recovering the still-open queue can't work, its write position hides the tail.
     */
    private FileConsumeQueue restartWithOneUnit(Path root) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(root.toString());
        when(queueProgress.reachesQueueCommitOffset(any(), anyInt(), anyLong())).thenReturn(true);
        when(queueProgress.getQueueOffset("HealthyTopic", 0)).thenReturn(0L);

        FileConsumeQueue queue = new FileConsumeQueue("HealthyTopic", 0, storeConfig, queueProgress);
        MessageBO messageBO = MessageBO.builder()
            .topic("HealthyTopic")
            .queueId(0)
            .commitOffset(100)
            .messageLength(256)
            .queueOffset(0)
            .build();
        messageBO.setSysFlag(0);
        queue.enqueue(CommitEvent.of(messageBO));

        queue.getMappedFileQueue().flush(0);
        queue.getMappedFileQueue().shutdown(0);

        FileConsumeQueue restarted = new FileConsumeQueue("HealthyTopic", 0, storeConfig, queueProgress);
        restarted.getMappedFileQueue().load();
        return restarted;
    }
}
