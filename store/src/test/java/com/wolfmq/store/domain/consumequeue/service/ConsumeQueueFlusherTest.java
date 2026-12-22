package com.wolfmq.store.domain.consumequeue.service;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.offset.DefaultQueueProgress;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.checkpoint.store.FileCheckpointStore;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffsetManager;
import com.wolfmq.common.domain.offset.index.IndexOffsetManager;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.domain.consumequeue.file.ConsumeQueueFlusher;
import com.wolfmq.store.domain.consumequeue.file.FileConsumeQueue;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class ConsumeQueueFlusherTest {

    private ConsumeQueueConfig config;
    private ConsumeQueueFlusher flusher;

    @BeforeEach
    void setUp() {
        config = new ConsumeQueueConfig();
        flusher = new ConsumeQueueFlusher(config, mock(QueueProgress.class));
    }

    @Test
    void testGetServiceName() {
        assertEquals("ConsumeQueueFlusher", flusher.getServiceName());
    }

    @Test
    void testRegisterAddsQueue() {
        FileConsumeQueue queue = mock(FileConsumeQueue.class);
        assertDoesNotThrow(() -> flusher.register(queue));
    }

    @Test
    void testRegisterSameQueueOnlyOnce() {
        FileConsumeQueue queue = mock(FileConsumeQueue.class);
        assertDoesNotThrow(() -> {
            flusher.register(queue);
            flusher.register(queue);
        });
    }

    @Test
    void shutdownFlushesEveryMappedFileAndSavesSnapshot(@TempDir Path tmpDir) throws Exception {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tmpDir.toString());
        ConsumeQueueConfig queueConfig = storeConfig.getConsumeQueue();
        queueConfig.setUnitSize(20);
        queueConfig.setFileSize(2000);
        queueConfig.setEnableInsertByFileChannel(false);

        QueueProgress queueProgress = createQueueProgress(tmpDir);
        FileConsumeQueue queue = new FileConsumeQueue("FlushTopic", 0, storeConfig, queueProgress);
        for (int index = 0; index < 105; index++) {
            queue.enqueue(createEvent(index));
        }
        assertEquals(2, queue.getMappedFileQueue().size());

        flusher = new ConsumeQueueFlusher(queueConfig, queueProgress);
        flusher.register(queue);
        flusher.start();
        flusher.shutdown();

        assertEquals(
            queue.getMappedFileQueue().getMaxOffset(),
            queue.getMappedFileQueue().getFlushPosition()
        );
        assertNotNull(queueProgress.getQueueSnapshot("FlushTopic", 0));

        queue.getMappedFileQueue().shutdown(0);
    }

    @Test
    void shutdownFlushKeepsPositionWhenEveryFileIsExactlyFull(@TempDir Path tmpDir) throws Exception {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tmpDir.toString());
        ConsumeQueueConfig queueConfig = storeConfig.getConsumeQueue();
        queueConfig.setUnitSize(20);
        queueConfig.setFileSize(2000);
        queueConfig.setEnableInsertByFileChannel(false);

        QueueProgress queueProgress = createQueueProgress(tmpDir);
        FileConsumeQueue queue = new FileConsumeQueue("FlushTopic", 0, storeConfig, queueProgress);
        // 100 units fill one file: both mapped files end up exactly full
        for (int index = 0; index < 200; index++) {
            queue.enqueue(createEvent(index));
        }
        assertEquals(2, queue.getMappedFileQueue().size());
        assertTrue(queue.getMappedFileQueue().getLastMappedFile().isFull());

        flusher = new ConsumeQueueFlusher(queueConfig, queueProgress);
        flusher.register(queue);
        flusher.start();
        flusher.shutdown();

        // the flush position must stay at the end of the last file,
        // not roll back to the first one
        assertEquals(
            queue.getMappedFileQueue().getMaxOffset(),
            queue.getMappedFileQueue().getFlushPosition()
        );

        queue.getMappedFileQueue().shutdown(0);
    }

    private QueueProgress createQueueProgress(Path dir) {
        FileCheckpointStore store = new FileCheckpointStore(
            ConfigMock.createStoreConfig(dir.resolve("queue-progress").toString())
        );
        OffsetCodec offsetCodec = new OffsetCodec(1);
        QueueOffsetManager assigner = new QueueOffsetManager(store, 1);

        return new DefaultQueueProgress(store, offsetCodec, assigner, new IndexOffsetManager(store, 1));
    }

    private CommitEvent createEvent(long queueOffset) {
        MessageBO messageBO = MessageBO.builder()
            .topic("FlushTopic")
            .queueId(0)
            .commitOffset(1000L + queueOffset)
            .messageLength(30)
            .tagsCode(8L)
            .queueOffset(queueOffset)
            .build();
        messageBO.setSysFlag(0);

        return CommitEvent.of(messageBO);
    }
}
