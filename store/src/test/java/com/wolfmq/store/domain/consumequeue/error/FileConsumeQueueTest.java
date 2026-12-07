package com.wolfmq.store.domain.consumequeue.error;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.offset.DefaultQueueProgress;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.checkpoint.store.FileCheckpointStore;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffsetAssigner;
import com.wolfmq.common.config.store.ConsumeQueueConfig;
import com.wolfmq.common.domain.consumequeue.QueueType;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.consumequeue.QueueUnit;
import com.wolfmq.common.domain.consumequeue.ConsumeQueue;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.common.testing.QueueMock;
import com.wolfmq.store.domain.consumequeue.file.FileConsumeQueue;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FileConsumeQueueTest {
    public static int MMAP_FILE_SIZE = 20 * 1000;

    @Test
    void testInsertAndSelect(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString(), QueueMock.createTopic(), 0, true);

        CommitEvent event = null;
        for (int i = 0; i < 10; i++) {
            event = createCommitEvent(queue);
            queue.enqueue(event);
        }

        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        QueueUnit first = queue.get(0);
        QueueUnit second = queue.get(1);
        QueueUnit third = queue.get(2);
        assertEquals(0, first.getQueueOffset());
        assertEquals(1, second.getQueueOffset());
        assertEquals(2, third.getQueueOffset());

        assertEquals(50, first.getCommitOffset());
        assertEquals(50, second.getCommitOffset());
        assertEquals(50, third.getCommitOffset());

        assertEquals(30, first.getMessageSize());
        assertEquals(30, second.getMessageSize());
        assertEquals(30, third.getMessageSize());

        List<QueueUnit> units = queue.get(0, 20);
        assertEquals(10, units.size());

        QueueUnit last = units.getLast();
        assertEquals(event.getMessageBO().getQueueOffset(), last.getQueueOffset());
        assertEquals(event.getMessageBO().getCommitOffset(), last.getCommitOffset());
        assertEquals(event.getMessageBO().getMessageLength(), last.getMessageSize());
        assertEquals(event.getMessageBO().getTagsCode(), last.getTagsCode());

        queue.destroy();
    }

    @Test
    void testInsertAndSelect_MmapPath(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString(), QueueMock.createTopic(), 0, false);

        CommitEvent event = null;
        for (int i = 0; i < 10; i++) {
            event = createCommitEvent(queue);
            queue.enqueue(event);
        }

        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        List<QueueUnit> units = queue.get(0, 10);
        assertEquals(10, units.size());

        assertEquals(0, units.get(0).getQueueOffset());
        assertEquals(9, units.getLast().getQueueOffset());
        assertEquals(50, units.get(0).getCommitOffset());
        assertEquals(30, units.get(0).getMessageSize());
        assertEquals(8, units.get(0).getTagsCode());

        queue.destroy();
    }

    @Test
    void testAssignOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        long firstOffset = queue.increaseOffset();
        assertEquals(0, firstOffset);

        long secondOffset = queue.increaseOffset();
        assertEquals(1, secondOffset);

        long thirdOffset = queue.increaseOffset();
        assertEquals(2, thirdOffset);

        queue.destroy();
    }

    @Test
    void testGetQueueType(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());
        assertEquals(QueueType.FILE, queue.getQueueType());
        queue.destroy();
    }

    @Test
    void testGetUnitSize(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());
        assertTrue(queue.getUnitSize() > 0);
        queue.destroy();
    }

    @Test
    void testGetMinOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        assertEquals(0, queue.getMinOffset());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEvent(queue));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        assertEquals(0, queue.getMinOffset());

        queue.destroy();
    }

    @Test
    void testGetMaxOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        assertEquals(0, queue.getMaxOffset());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEventWithConsumeOffset(queue, i));
        }

        // increaseOffset 是 getAndAdd：5 次入队后 maxOffset 指向下一个下标
        assertEquals(5, queue.getMaxOffset());

        queue.destroy();
    }

    @Test
    void testSetMinOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEvent(queue));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        queue.setMinOffset(2);

        assertEquals(2, queue.getMinOffset());

        assertNull(queue.get(0));
        assertNotNull(queue.get(2));

        queue.destroy();
    }

    @Test
    void testSetMaxOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEvent(queue));
        }

        queue.setMaxOffset(3);

        assertEquals(3, queue.getMaxOffset());

        queue.destroy();
    }

    @Test
    void testRollToOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        long rolled1 = queue.rollToOffset(0);
        assertEquals(1000, rolled1);

        long rolled2 = queue.rollToOffset(100);
        long unitCount = MMAP_FILE_SIZE / queue.getUnitSize();
        assertEquals(100 + 1000 - 100 % 1000, rolled2);

        long rolled3 = queue.rollToOffset(MMAP_FILE_SIZE - 1);
        assertEquals(MMAP_FILE_SIZE, rolled3);

        queue.destroy();
    }

    @Test
    void testLoad(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEventWithCommitOffset(queue, 50 + i));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        String topic = queue.getTopic();
        int queueId = queue.getQueueId();

        // queue.destroy();

        ConsumeQueue reloadedQueue = createConsumeQueue(tmpDir.toString(), topic, queueId);
        reloadedQueue.load();

        // TODO: UPDATE maxOffset while loading
        // assertEquals(55, reloadedQueue.getMaxOffset());

        reloadedQueue.destroy();
    }

    @Test
    void testFlush(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 3; i++) {
            queue.enqueue(createCommitEvent(queue));
        }

        assertDoesNotThrow(() -> ((FileConsumeQueue) queue).getMappedFileQueue().flush(0));
        assertDoesNotThrow(() -> ((FileConsumeQueue) queue).getMappedFileQueue().flush(1));

        queue.destroy();
    }

    @Test
    void testDestroy(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEvent(queue));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        assertDoesNotThrow(queue::destroy);

        // destroy 只清理映射文件，不重置内存计数器
        assertEquals(0, queue.getMinOffset());
        assertEquals(5, queue.getMaxOffset());
    }


    @Test
    void testGetMultiple(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 10; i++) {
            queue.enqueue(createCommitEvent(queue));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        List<QueueUnit> all = queue.get(0, 10);
        assertEquals(10, all.size());

        List<QueueUnit> partial = queue.get(2, 5);
        assertEquals(5, partial.size());
        assertEquals(2, partial.get(0).getQueueOffset());

        List<QueueUnit> exceed = queue.get(5, 100);
        assertEquals(5, exceed.size());

        queue.destroy();
    }

    @Test
    void testGetBeyondMinOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        queue.setMinOffset(3);
        queue.setMaxOffset(3);

        for (int i = 0; i < 5; i++) {
            long queueOffset = queue.increaseOffset();
            queue.enqueue(createCommitEventWithConsumeOffset(queue, queueOffset));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);


        QueueUnit unit = queue.get(0);
        assertNull(unit);

        QueueUnit unit2 = queue.get(2);
        assertNull(unit2);

        QueueUnit unit3 = queue.get(3);
        assertNotNull(unit3);
        assertEquals(3, unit3.getQueueOffset());

        queue.destroy();
    }

    @Test
    void testGetBeyondMaxOffset(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        for (int i = 0; i < 5; i++) {
            queue.enqueue(createCommitEvent(queue));
        }
        ((FileConsumeQueue) queue).getMappedFileQueue().flush(0);

        QueueUnit unit = queue.get(10);
        assertNull(unit);

        queue.destroy();
    }

    @Test
    void testEmptyQueueOperations(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        assertEquals(0, queue.getMinOffset());
        assertEquals(0, queue.getMaxOffset());
        assertTrue(queue.get(0, 10).isEmpty());

        queue.destroy();
    }

    @Test
    void testQueueInfo(@TempDir Path tmpDir) {
        ConsumeQueue queue = createConsumeQueue(tmpDir.toString());

        assertEquals(0, queue.getQueueId());
        assertTrue(queue.getUnitSize() > 0);

        queue.destroy();
    }

    private ConsumeQueue createConsumeQueue(String dir) {
        return createConsumeQueue(dir, QueueMock.createTopic(), 0);
    }

    private ConsumeQueue createConsumeQueue(String dir, String topic, int queueId) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        ConsumeQueueConfig queueConfig = storeConfig.getConsumeQueue();
        queueConfig.setFileSize(MMAP_FILE_SIZE);
        queueConfig.setEnableInsertByFileChannel(false);

        return new FileConsumeQueue(
            topic,
            queueId,
            storeConfig,
            createQueueProgress(dir)
        );
    }

    private ConsumeQueue createConsumeQueue(String dir, String topic, int queueId, boolean byFileChannel) {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        ConsumeQueueConfig queueConfig = storeConfig.getConsumeQueue();
        queueConfig.setFileSize(MMAP_FILE_SIZE);
        queueConfig.setEnableInsertByFileChannel(byFileChannel);

        return new FileConsumeQueue(
            topic,
            queueId,
            storeConfig,
            createQueueProgress(dir)
        );
    }

    private QueueProgress createQueueProgress(String dir) {
        FileCheckpointStore store = new FileCheckpointStore(dir + "/queue-progress");
        OffsetCodec offsetCodec = new OffsetCodec(1);
        QueueOffsetAssigner assigner = new QueueOffsetAssigner(store);

        return new DefaultQueueProgress(store, offsetCodec, assigner);
    }

    private CommitEvent createCommitEvent(ConsumeQueue queue) {
        return createCommitEventWithCommitOffset(queue, 50L);
    }

    private CommitEvent createCommitEventWithCommitOffset(ConsumeQueue queue, long commitOffset) {
        long offset = queue.increaseOffset();
        MessageBO messageBO = MessageMock.createMessage(
            queue.getTopic(),
            queue.getQueueId(),
            offset
        );

        messageBO.setMessageLength(30);
        messageBO.setCommitOffset(commitOffset);
        messageBO.setTagsCode(8L);

        return CommitEvent.of(messageBO);
    }

    private CommitEvent createCommitEventWithConsumeOffset(ConsumeQueue queue, long queueOffset) {
        long offset = queue.increaseOffset();
        MessageBO messageBO = MessageMock.createMessage(
            queue.getTopic(),
            queue.getQueueId(),
            offset
        );

        messageBO.setCommitOffset(0L);
        messageBO.setMessageLength(30);
        messageBO.setQueueOffset(queueOffset);
        messageBO.setTagsCode(8L);

        return CommitEvent.of(messageBO);
    }
}
