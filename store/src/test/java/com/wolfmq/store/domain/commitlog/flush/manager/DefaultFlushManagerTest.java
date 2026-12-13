package com.wolfmq.store.domain.commitlog.flush.manager;

import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.domain.commitlog.flush.FlushType;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.domain.commitlog.file.flush.manager.DefaultFlushManager;
import com.wolfmq.store.infra.file.DefaultMappedFileQueue;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class DefaultFlushManagerTest {

    private CommitConfig commitConfig;
    private MappedFileQueue mappedFileQueue;
    private QueueProgress queueProgress;
    private FileCommitLog commitLog;

    @BeforeEach
    void setUp() {
        commitConfig = new CommitConfig();
        mappedFileQueue = mock(MappedFileQueue.class);
        queueProgress = mock(QueueProgress.class);

        commitLog = mock(FileCommitLog.class);
        when(commitLog.getCommitConfig()).thenReturn(commitConfig);
        when(commitLog.getMappedFileQueue()).thenReturn(mappedFileQueue);
        when(commitLog.getOffsetCodec()).thenReturn(new OffsetCodec(0, commitConfig.getMaxShardingNumber()));
    }

    @Test
    void testConstructorWithShardId() {
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);
        assertNotNull(manager);
    }

    @Test
    void testConstructorWithoutShardId() {
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);
        assertNotNull(manager);
    }

    @Test
    void testAsyncFlushReturnsSuccess() {
        commitConfig.setFlushType(FlushType.ASYNC);
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);

        InsertResult insertResult = mock(InsertResult.class);
        when(insertResult.getWroteOffset()).thenReturn(100L);
        when(insertResult.getWroteBytes()).thenReturn(50);
        MessageBO messageBO = mock(MessageBO.class);
        when(messageBO.isWaitStore()).thenReturn(false);

        EnqueueFuture future = manager.flush(insertResult, messageBO);
        assertNotNull(future);
    }

    @Test
    void testSyncFlushWithoutWait() {
        commitConfig.setFlushType(FlushType.SYNC);
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);

        InsertResult insertResult = mock(InsertResult.class);
        when(insertResult.getWroteOffset()).thenReturn(100L);
        when(insertResult.getWroteBytes()).thenReturn(50);
        MessageBO messageBO = mock(MessageBO.class);
        when(messageBO.isWaitStore()).thenReturn(false);

        EnqueueFuture future = manager.flush(insertResult, messageBO);
        assertNotNull(future);
    }

    @Test
    void testSyncFlushWithWait() {
        commitConfig.setFlushType(FlushType.SYNC);
        commitConfig.setFlushTimeout(5000);
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);

        InsertResult insertResult = mock(InsertResult.class);
        when(insertResult.getWroteOffset()).thenReturn(100L);
        when(insertResult.getWroteBytes()).thenReturn(50);
        MessageBO messageBO = mock(MessageBO.class);
        when(messageBO.isWaitStore()).thenReturn(true);

        EnqueueFuture future = manager.flush(insertResult, messageBO);
        assertNotNull(future);
    }

    @Test
    void testAsyncFlushWithWriteCache() {
        commitConfig.setFlushType(FlushType.ASYNC);
        commitConfig.setEnableWriteCache(true);
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);

        InsertResult insertResult = mock(InsertResult.class);
        when(insertResult.getWroteOffset()).thenReturn(100L);
        when(insertResult.getWroteBytes()).thenReturn(50);
        MessageBO messageBO = mock(MessageBO.class);
        when(messageBO.isWaitStore()).thenReturn(false);

        EnqueueFuture future = manager.flush(insertResult, messageBO);
        assertNotNull(future);
    }

    @Test
    void testFlushWithZeroWroteBytes() {
        commitConfig.setFlushType(FlushType.ASYNC);
        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);

        InsertResult insertResult = mock(InsertResult.class);
        when(insertResult.getWroteOffset()).thenReturn(0L);
        when(insertResult.getWroteBytes()).thenReturn(0);
        MessageBO messageBO = mock(MessageBO.class);
        when(messageBO.isWaitStore()).thenReturn(false);

        EnqueueFuture future = manager.flush(insertResult, messageBO);
        assertNotNull(future);
    }

    @Test
    void testSyncFlushWritesCommitEndOffsetToCheckpoint(@TempDir Path tempDir) throws Exception {
        commitConfig.setFlushType(FlushType.SYNC);
        // real queue so the flusher reads a real flush position while flushing
        MappedFileQueue realQueue = new DefaultMappedFileQueue(tempDir.toString(), 1024 * 1024);
        realQueue.createMappedFileByStartOffset(0);
        // the record is in the file, so the first flush reaches its end
        realQueue.getLastMappedFile().insert(new byte[192]);
        when(commitLog.getMappedFileQueue()).thenReturn(realQueue);

        DefaultFlushManager manager = new DefaultFlushManager(commitLog, queueProgress);
        manager.start();
        try {
            // messageBO.getCommitOffset() is encode(start) = start * 100 + shardId;
            // the flusher must record encode(start + messageLength), NOT the start
            MessageBO messageBO = mock(MessageBO.class);
            when(messageBO.getCommitOffset()).thenReturn(0L);
            when(messageBO.getMessageLength()).thenReturn(192);
            when(messageBO.isWaitStore()).thenReturn(true);

            InsertResult insertResult = mock(InsertResult.class);
            when(insertResult.getWroteOffset()).thenReturn(0L);
            when(insertResult.getWroteBytes()).thenReturn(192);

            EnqueueFuture future = manager.flush(insertResult, messageBO);
            future.getFuture().get(5, TimeUnit.SECONDS);

            verify(queueProgress).updateCommitOffset(192L * commitConfig.getMaxShardingNumber());
        } finally {
            manager.shutdown();
        }
    }
}
