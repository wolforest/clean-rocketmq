package com.wolfmq.store.domain.commitlog.it;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.codec.MessageEncoder;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.infra.file.DefaultMappedFileQueue;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * the commitlog over its real flush manager, the flush type is SYNC by default
 */
class CommitLogFlushIntegrationTest {
    private static final int FILE_SIZE = 1024 * 1024;
    private static final long FLUSH_TIMEOUT_SECONDS = 10;

    @TempDir
    Path tmpDir;

    private StoreConfig storeConfig;
    private QueueProgress queueProgress;

    @BeforeEach
    void setUp() {
        storeConfig = ConfigMock.createStoreConfig(tmpDir.toString());
        storeConfig.getCommit().setFileSize(FILE_SIZE);
        // the encoded offset equals the raw one
        storeConfig.getCommit().setMaxShardingNumber(1);

        queueProgress = mock(QueueProgress.class);
    }

    @Test
    void testSyncFlushWaitsForRecordInSecondFile() throws Exception {
        Path dir = tmpDir.resolve("commitlog");
        FileCommitLog commitLog = createCommitLog(dir, queueProgress);
        MappedFileQueue fileQueue = commitLog.getMappedFileQueue();
        commitLog.start();
        try {
            insertUntilRoll(commitLog);

            // the caller waits for this record, it sits in the second file
            EnqueueResult result = commitLog.insert(createMessage(1024))
                .getFuture().get(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertEquals(EnqueueStatus.PUT_OK, result.getStatus());
            assertEquals(commitLog.getMaxOffset(), fileQueue.getFlushPosition());
            assertEquals(commitLog.getMaxOffset() - FILE_SIZE, fileQueue.getLastMappedFile().getFlushPosition());
        } finally {
            commitLog.shutdown();
            commitLog.destroy();
        }
    }

    @Test
    void testRecoveryRestoresFlushWatermark() throws Exception {
        Path dir = tmpDir.resolve("commitlog");
        long maxOffset;

        FileCommitLog first = createCommitLog(dir, queueProgress);
        first.start();
        try {
            insertUntilRoll(first);
            EnqueueResult result = first.insert(createMessage(1024))
                .getFuture().get(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertTrue(result.isSuccess());

            maxOffset = first.getMaxOffset();
        } finally {
            first.shutdown();
        }

        // restart: the checkpoint proves a clean shutdown and holds the end of the last flushed record
        when(queueProgress.isShutdownSuccessfully()).thenReturn(true);
        when(queueProgress.getCommitOffset(0)).thenReturn(maxOffset);

        FileCommitLog restarted = createCommitLog(dir, queueProgress);
        restarted.initialize();
        try {
            assertEquals(maxOffset, restarted.getMaxOffset());
            assertEquals(maxOffset, restarted.getMappedFileQueue().getFlushPosition());
            assertEquals(maxOffset, restarted.getMappedFileQueue().getCommitPosition());
        } finally {
            restarted.destroy();
        }
    }

    /**
     * appends records nobody waits for until one doesn't fit into the first file
     */
    private void insertUntilRoll(FileCommitLog commitLog) throws Exception {
        MessageBO messageBO = createMessage(16 * 1024);
        messageBO.setWaitStore(false);

        while (commitLog.getMappedFileQueue().size() < 2) {
            assertTrue(commitLog.insert(messageBO).get().isSuccess());
        }
    }

    private MessageBO createMessage(int messageSize) {
        MessageBO messageBO = MessageMock.createMessage(messageSize);

        // the flush request waits for the end of the record, which is derived
        // from the message length, so a message inserted without the encoder
        // has to carry it
        messageBO.setMessageLength(MessageEncoder.calculateMessageLength(messageBO));
        return messageBO;
    }

    private FileCommitLog createCommitLog(Path dir, QueueProgress queueProgress) {
        MappedFileQueue mappedFileQueue = new DefaultMappedFileQueue(dir.toString(), FILE_SIZE);
        return new FileCommitLog(storeConfig, 0, mappedFileQueue, queueProgress);
    }
}
