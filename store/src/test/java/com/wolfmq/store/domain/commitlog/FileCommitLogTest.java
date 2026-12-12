package com.wolfmq.store.domain.commitlog;

import cn.coderule.common.lang.type.Pair;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.codec.MessageEncoder;
import com.wolfmq.common.domain.message.property.MessageConst;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.store.domain.commitlog.file.flush.manager.FlushManager;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.store.domain.commitlog.file.flush.manager.SyncFlushManager;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.infra.file.DefaultMappedFileQueue;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class FileCommitLogTest {
    public static int MMAP_FILE_SIZE = 1024 * 1024;

    // ==================== Existing Tests ====================

    @Test
    void testInsertAndSelectMessage(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);

        EnqueueFuture future = commitLog.insert(messageBO);
        EnqueueResult result = future.get();
        assertNotNull(result);

        MessageBO newMessage = commitLog.select(messageBO.getCommitOffset());
        assertNotNull(newMessage);
        assertEquals(messageBO.getCommitOffset(), newMessage.getCommitOffset());
        assertEquals(messageBO.getBody().length, newMessage.getBody().length);
        assertEquals(messageBO.getTopic(), newMessage.getTopic());

        assertEquals(messageBO.getTopicLength(), newMessage.getTopicLength());
        assertEquals(messageBO.getBodyLength(), newMessage.getBodyLength());
        assertEquals(messageBO.getPropertyLength(), newMessage.getPropertyLength());
        assertEquals(messageBO.getMessageLength(), newMessage.getMessageLength());

        commitLog.destroy();
    }

    @Test
    void testAssignCommitOffset(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO first = createMessage(encoder);

        EnqueueFuture future = commitLog.insert(first);
        EnqueueResult result = future.get();
        assertNotNull(result);
        assertTrue(first.getCommitOffset() >= 0);

        // the offset is assigned by insert
        MessageBO second = createMessage(encoder);
        assertNotNull(commitLog.insert(second).get());
        assertTrue(second.getCommitOffset() >= 0);
        assertTrue(second.getCommitOffset() > first.getCommitOffset());

        // commitOffset is an encoded global offset: position * maxShardingNumber + shardId
        OffsetCodec offsetCodec = ((FileCommitLog) commitLog).getOffsetCodec();
        long diff = second.getCommitOffset() - first.getCommitOffset();
        assertEquals(offsetCodec.encode(first.getMessageLength()), diff);

        commitLog.destroy();
    }

    // ==================== Insert Tests ====================

    @Test
    void testInsertMultipleMessages(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        int messageCount = 10;
        long[] offsets = new long[messageCount];

        for (int i = 0; i < messageCount; i++) {
            MessageBO messageBO = createMessage(encoder);
            EnqueueFuture future = commitLog.insert(messageBO);
            EnqueueResult result = future.get();

            assertNotNull(result);
            assertTrue(result.isSuccess());
            offsets[i] = messageBO.getCommitOffset();
        }

        // offsets should be strictly increasing
        for (int i = 1; i < messageCount; i++) {
            assertTrue(offsets[i] > offsets[i - 1]);
        }

        commitLog.destroy();
    }

    @Test
    void testInsertDifferentSizes(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        int[] bodySizes = {100, 1024, 1024 * 2, 1024 * 5};

        for (int bodySize : bodySizes) {
            MessageBO messageBO = MessageMock.createMessage("TEST_TOPIC", bodySize);
            encoder.calculate(messageBO);

            EnqueueFuture future = commitLog.insert(messageBO);
            EnqueueResult result = future.get();

            assertNotNull(result);
            assertTrue(result.isSuccess());

            // select and verify body length
            // commitOffset is a global offset; FileCommitLog.select expects a local position
            OffsetCodec offsetCodec = ((FileCommitLog) commitLog).getOffsetCodec();
            long localOffset = offsetCodec.decode(messageBO.getCommitOffset());
            MessageBO selected = commitLog.select(localOffset);
            assertNotNull(selected);
            assertTrue(selected.isValid());
            assertEquals(bodySize, selected.getBody().length);
        }

        commitLog.destroy();
    }

    @Test
    void testInsertWithProperties(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = MessageMock.createMessage();
        messageBO.getProperties().put("KEY1", "VALUE1");
        messageBO.getProperties().put("KEY2", "VALUE2");
        encoder.calculate(messageBO);

        EnqueueFuture future = commitLog.insert(messageBO);
        EnqueueResult result = future.get();
        assertTrue(result.isSuccess());

        MessageBO selected = commitLog.select(messageBO.getCommitOffset());
        assertNotNull(selected);
        assertTrue(selected.isValid());
        assertNotNull(selected.getProperties());

        commitLog.destroy();
    }

    // ==================== Select Tests ====================

    @Test
    void testSelectWithOffsetAndSize(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);

        commitLog.insert(messageBO);

        // select(offset, size)
        MessageBO selected = commitLog.select(messageBO.getCommitOffset(), messageBO.getMessageLength());
        assertNotNull(selected);
        assertTrue(selected.isValid());
        assertEquals(messageBO.getTopic(), selected.getTopic());
        assertEquals(messageBO.getBody().length, selected.getBody().length);

        commitLog.destroy();
    }

    @Test
    void testSelectInvalidOffset(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);
        commitLog.insert(messageBO);

        // offset beyond written data
        MessageBO notFound = commitLog.select(MMAP_FILE_SIZE * 2L);
        assertNotNull(notFound);
        assertFalse(notFound.isValid());

        commitLog.destroy();
    }

    @Test
    void testSelectBuffer(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);
        commitLog.insert(messageBO);

        // selectBuffer(offset) - returns from offset to end of write position
        SelectedMappedBuffer buffer = commitLog.selectBuffer(messageBO.getCommitOffset());
        assertNotNull(buffer);
        assertTrue(buffer.getSize() >= messageBO.getMessageLength());
        buffer.release();

        commitLog.destroy();
    }

    @Test
    void testSelectBufferWithSize(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);
        commitLog.insert(messageBO);

        // selectBuffer(offset, size)
        SelectedMappedBuffer buffer = commitLog.selectBuffer(
            messageBO.getCommitOffset(), messageBO.getMessageLength());
        assertNotNull(buffer);
        assertEquals(messageBO.getMessageLength(), buffer.getSize());
        buffer.release();

        commitLog.destroy();
    }

    @Test
    void testSelectBufferInvalidOffset(@TempDir Path tmpDir) {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        SelectedMappedBuffer buffer = commitLog.selectBuffer(MMAP_FILE_SIZE * 2L);
        assertNull(buffer);

        commitLog.destroy();
    }

    // ==================== AssignCommitOffset Tests ====================

    @Test
    void testAssignCommitOffset_ThreeMessages(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO m1 = createMessage(encoder);
        MessageBO m2 = createMessage(encoder);
        MessageBO m3 = createMessage(encoder);

        commitLog.insert(m1);
        commitLog.insert(m2);
        commitLog.insert(m3);

        // offsets should be sequential encoded global offsets: 0, len1, len1+len2
        OffsetCodec offsetCodec = ((FileCommitLog) commitLog).getOffsetCodec();
        assertEquals(0, m1.getCommitOffset());
        assertEquals(offsetCodec.encode(m1.getMessageLength()), m2.getCommitOffset());
        assertEquals(offsetCodec.encode(m1.getMessageLength() + m2.getMessageLength()), m3.getCommitOffset());

        commitLog.destroy();
    }

    // ==================== Offset Query Tests ====================

    @Test
    void testMinMaxOffset_EmptyCommitLog(@TempDir Path tmpDir) {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        assertEquals(0, commitLog.getMinOffset());
        assertEquals(0, commitLog.getMaxOffset());

        commitLog.destroy();
    }

    @Test
    void testMinMaxOffset_AfterInsert(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);

        commitLog.insert(messageBO);

        assertEquals(0, commitLog.getMinOffset());
        assertEquals(messageBO.getMessageLength(), commitLog.getMaxOffset());

        commitLog.destroy();
    }

    @Test
    void testMaxOffset_GrowsWithInserts(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());

        long prevMax = commitLog.getMaxOffset();
        for (int i = 0; i < 5; i++) {
            MessageBO messageBO = createMessage(encoder);
            commitLog.insert(messageBO);

            long newMax = commitLog.getMaxOffset();
            assertTrue(newMax > prevMax);
            prevMax = newMax;
        }

        commitLog.destroy();
    }

    // ==================== Flush Tests ====================

    @Test
    void testFlushedOffset(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);

        commitLog.insert(messageBO);

        // SyncCommitLogFlusher flushes immediately, so flushedOffset should advance
        long flushedOffset = commitLog.getFlushedPosition();
        assertTrue(flushedOffset > 0);
        assertEquals(flushedOffset, commitLog.getMaxOffset());

        commitLog.destroy();
    }

    @Test
    void testUnFlushedSize(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);

        commitLog.insert(messageBO);

        // with SyncCommitLogFlusher, unFlushedSize should be 0 after insert
        assertEquals(0, commitLog.getUnFlushedSize());

        commitLog.destroy();
    }

    // ==================== Raw Insert Tests ====================

    @Test
    void testRawInsertAndSelect(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        // first insert a message to create a mapped file
        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);
        commitLog.insert(messageBO);

        long maxOffset = commitLog.getMaxOffset();

        // raw insert at current max offset
        byte[] rawData = "hello raw data".getBytes();
        InsertResult rawResult = commitLog.insert(maxOffset, rawData, 0, rawData.length);
        assertNotNull(rawResult);

        commitLog.destroy();
    }

    @Test
    void testRawInsert_InvalidOffset(@TempDir Path tmpDir) {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        byte[] rawData = "test".getBytes();
        // no mapped file exists at this offset
        InsertResult result = commitLog.insert(MMAP_FILE_SIZE * 10L, rawData, 0, rawData.length);
        assertNotNull(result);
        assertFalse(result.isSuccess());

        commitLog.destroy();
    }

    // ==================== Destroy Tests ====================

    @Test
    void testDestroy(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = createMessage(encoder);
        commitLog.insert(messageBO);

        assertTrue(commitLog.getMaxOffset() > 0);

        commitLog.destroy();

        // after destroy, queue should be empty
        assertEquals(0, commitLog.getMaxOffset());
    }

    // ==================== MappedFileQueue Access ====================

    @Test
    void testGetMappedFileQueue(@TempDir Path tmpDir) {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);

        MappedFileQueue queue = commitLog.getMappedFileQueue();
        assertNotNull(queue);

        commitLog.destroy();
    }

    // ==================== Different Topics ====================

    @Test
    void testInsertDifferentTopics(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        String[] topics = {"TOPIC_A", "TOPIC_B", "TOPIC_C"};

        for (String topic : topics) {
            MessageBO messageBO = MessageMock.createMessage(topic, 100);
            encoder.calculate(messageBO);

            EnqueueFuture future = commitLog.insert(messageBO);
            EnqueueResult result = future.get();
            assertTrue(result.isSuccess());

            // commitOffset is a global offset; FileCommitLog.select expects a local position
            OffsetCodec offsetCodec = ((FileCommitLog) commitLog).getOffsetCodec();
            long localOffset = offsetCodec.decode(messageBO.getCommitOffset());
            MessageBO selected = commitLog.select(localOffset);
            assertNotNull(selected);
            assertTrue(selected.isValid());
            assertEquals(topic, selected.getTopic());
        }

        commitLog.destroy();
    }

    // ==================== EnqueueResult Verification ====================

    @Test
    void testEnqueueResult_Fields(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        CommitLog commitLog = createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        MessageBO messageBO = MessageMock.createMessage("RESULT_TEST", 100, 3, 42);
        encoder.calculate(messageBO);

        EnqueueFuture future = commitLog.insert(messageBO);
        EnqueueResult result = future.get();

        assertNotNull(result);
        assertTrue(result.isSuccess());
        assertFalse(result.isFailure());
        assertEquals(EnqueueStatus.PUT_OK, result.getStatus());
        assertEquals(3, result.getQueueId());
        assertEquals(42, result.getQueueOffset());
        assertTrue(result.getCommitOffset() >= 0);

        commitLog.destroy();
    }

    // ==================== Select From Buffer ====================

    @Test
    void testSelectFromBufferWalksRecords(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        for (int i = 0; i < 3; i++) {
            commitLog.insert(createMessage(encoder)).get();
        }

        SelectedMappedBuffer buffer = commitLog.selectBuffer(commitLog.getMinOffset());
        assertNotNull(buffer);
        try {
            ByteBuffer byteBuffer = buffer.getByteBuffer();
            long lastCommitOffset = -1;
            for (int i = 0; i < 3; i++) {
                MessageBO messageBO = commitLog.select(byteBuffer);
                assertNotNull(messageBO);
                assertTrue(messageBO.isValid());
                assertTrue(messageBO.getCommitOffset() > lastCommitOffset);
                lastCommitOffset = messageBO.getCommitOffset();
            }
            assertEquals(byteBuffer.limit(), byteBuffer.position());

            // the write frontier is reached
            assertNull(commitLog.select(byteBuffer));
        } finally {
            buffer.release();
        }

        commitLog.destroy();
    }

    @Test
    void testSelectFromBufferStopsOnIncompleteRecord(@TempDir Path tmpDir) {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        ByteBuffer encoded = encoder.encode(createMessage(encoder));
        byte[] truncated = new byte[encoded.remaining() - 10];
        encoded.get(truncated);

        // the raw insert never creates a mapped file
        commitLog.getMappedFileQueue().getOrCreateMappedFileForSize(100);
        commitLog.insert(0, truncated, 0, truncated.length);

        SelectedMappedBuffer buffer = commitLog.selectBuffer(0);
        assertNotNull(buffer);
        try {
            ByteBuffer byteBuffer = buffer.getByteBuffer();
            int position = byteBuffer.position();

            assertNull(commitLog.select(byteBuffer));
            assertEquals(position, byteBuffer.position());
        } finally {
            buffer.release();
        }

        commitLog.destroy();
    }

    @Test
    void testSelectFromBufferReturnsBlankOnZeroTail(@TempDir Path tmpDir) throws ExecutionException, InterruptedException {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);

        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());
        commitLog.insert(createMessage(encoder)).get();

        // a rolled file is loaded back as a full file, its unwritten tail reads as zeros
        commitLog.getMappedFileQueue().getMappedFileByOffset(0).setInsertPosition(MMAP_FILE_SIZE);

        SelectedMappedBuffer buffer = commitLog.selectBuffer(0);
        assertNotNull(buffer);
        try {
            ByteBuffer byteBuffer = buffer.getByteBuffer();
            assertTrue(commitLog.select(byteBuffer).isValid());
            assertTrue(commitLog.select(byteBuffer).isBlank());
        } finally {
            buffer.release();
        }

        commitLog.destroy();
    }

    // ==================== Roll ====================

    @Test
    void testRollFillsTailWithBlankRecord(@TempDir Path tmpDir) throws Exception {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);

        long tailOffset = insertUntilRoll(commitLog, new MessageEncoder(storeConfig.getMessage()));
        MappedFile first = commitLog.getMappedFileQueue().getMappedFileByIndex(0);

        // the rolled file is full and its tail is one blank record
        assertTrue(first.isFull());
        int tailLength = MMAP_FILE_SIZE - (int) tailOffset;
        SelectedMappedBuffer buffer = commitLog.selectBuffer(tailOffset);
        assertNotNull(buffer);
        try {
            assertEquals(tailLength, buffer.getByteBuffer().getInt());
            assertEquals(MessageConst.BLANK_MAGIC_CODE, buffer.getByteBuffer().getInt());
        } finally {
            buffer.release();
        }

        // the record which didn't fit starts the next file
        assertTrue(commitLog.select(MMAP_FILE_SIZE).isValid());

        commitLog.destroy();
    }

    @Test
    void testFlushWatermarkCrossesRolledFile(@TempDir Path tmpDir) throws Exception {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);

        insertUntilRoll(commitLog, new MessageEncoder(storeConfig.getMessage()));
        MappedFileQueue queue = commitLog.getMappedFileQueue();

        // flush() handles one file per call: the watermark must reach the second file
        for (int i = 0; i < 10 && queue.getFlushPosition() < commitLog.getMaxOffset(); i++) {
            queue.flush(0);
        }

        assertEquals(commitLog.getMaxOffset(), queue.getFlushPosition());
        assertEquals(commitLog.getMaxOffset() - MMAP_FILE_SIZE, queue.getLastMappedFile().getFlushPosition());
        assertEquals(0, commitLog.getUnFlushedSize());

        commitLog.destroy();
    }

    @Test
    void testRollCompletesTailWhenBlankRecordDoesNotFit(@TempDir Path tmpDir) throws Exception {
        String dir = tmpDir.toString();
        StoreConfig storeConfig = ConfigMock.createStoreConfig(dir);
        FileCommitLog commitLog = (FileCommitLog) createCommitLog(dir, storeConfig);
        MessageEncoder encoder = new MessageEncoder(storeConfig.getMessage());

        insertUntilRoll(commitLog, encoder);
        MappedFile last = commitLog.getMappedFileQueue().getLastMappedFile();

        // the record fits into the tail of the last file, but not together with the blank record
        int writePosition = last.getWritePosition();
        MessageBO messageBO = createMessageOfLength(encoder, MMAP_FILE_SIZE - writePosition - 4);
        assertTrue(last.canWrite(messageBO.getMessageLength()));

        // the file is completed and the record starts the next one
        assertTrue(commitLog.insert(messageBO).get().isSuccess());
        assertTrue(last.isFull());
        assertTrue(commitLog.select(MMAP_FILE_SIZE).isValid());

        commitLog.destroy();
    }

    /**
     * inserts records until one doesn't fit into the first file any more.
     *
     * @return the offset where the data of the first file ends
     */
    private long insertUntilRoll(FileCommitLog commitLog, MessageEncoder encoder) throws Exception {
        MessageBO messageBO = MessageMock.createMessage(16 * 1024);
        encoder.calculate(messageBO);

        long tailOffset = 0;
        while (commitLog.getMappedFileQueue().size() < 2) {
            tailOffset = commitLog.getMaxOffset();
            assertTrue(commitLog.insert(messageBO).get().isSuccess());
        }

        return tailOffset;
    }

    /**
     * a message whose encoded record has the given length
     */
    private MessageBO createMessageOfLength(MessageEncoder encoder, int length) {
        MessageBO probe = MessageMock.createMessage(0);
        encoder.calculate(probe);

        MessageBO messageBO = MessageMock.createMessage(length - probe.getMessageLength());
        encoder.calculate(messageBO);

        assertEquals(length, messageBO.getMessageLength());
        return messageBO;
    }

    // ==================== Helper Methods ====================

    private CommitLog createCommitLog(String dir, StoreConfig storeConfig) {
        MappedFileQueue queue = new DefaultMappedFileQueue(dir, MMAP_FILE_SIZE);

        CommitConfig commitConfig = storeConfig.getCommit();
        commitConfig.setFileSize(MMAP_FILE_SIZE);

        FlushManager flusher = new SyncFlushManager(queue);
        return new FileCommitLog(storeConfig, 0, queue, flusher);
    }

    private MessageBO createMessage(MessageEncoder encoder) {
        MessageBO messageBO = MessageMock.createMessage();

        Pair<Boolean, Set<String>> validate = MessageEncoder.validate(messageBO);
        if (!validate.getLeft()) {
            throw new IllegalArgumentException("Invalid message: " + validate.getRight());
        }

        encoder.calculate(messageBO);
        return messageBO;
    }
}
