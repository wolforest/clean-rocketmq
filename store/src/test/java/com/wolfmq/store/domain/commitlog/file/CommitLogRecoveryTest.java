package com.wolfmq.store.domain.commitlog.file;

import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class CommitLogRecoveryTest {

    private static final int MAX_SHARDING_NUMBER = 100;

    private FileCommitLog commitLog;
    private QueueProgress queueProgress;
    private MappedFileQueue mappedFileQueue;
    private CommitLogRecovery recovery;

    @BeforeEach
    void setUp() {
        commitLog = mock(FileCommitLog.class);
        queueProgress = mock(QueueProgress.class);
        mappedFileQueue = mock(MappedFileQueue.class);

        when(commitLog.getMappedFileQueue()).thenReturn(mappedFileQueue);
        when(commitLog.getShardId()).thenReturn(0);
        when(commitLog.getOffsetCodec()).thenReturn(new OffsetCodec(0, MAX_SHARDING_NUMBER));
        when(mappedFileQueue.isEmpty()).thenReturn(false);

        // after the stubs: the constructor caches the queue and the codec it reads
        recovery = new CommitLogRecovery(commitLog, queueProgress);
    }

    /**
     * checkpoint value = encode(endOffset) = endOffset * MAX_SHARDING_NUMBER + shardId
     */
    private long encode(long endOffset) {
        return endOffset * MAX_SHARDING_NUMBER;
    }

    @Test
    void recoverSkipsEmptyQueue() {
        when(mappedFileQueue.isEmpty()).thenReturn(true);

        recovery.recover();

        verify(queueProgress, never()).getCommitOffset(anyInt());
    }

    @Test
    void cleanShutdownTrustsCheckpointEndWithoutScanning() {
        long endOffset = 960L;
        MappedFile mappedFile = mock(MappedFile.class);
        when(mappedFile.getMinOffset()).thenReturn(0L);
        when(queueProgress.getCommitOffset(0)).thenReturn(encode(endOffset));
        when(queueProgress.isShutdownSuccessfully()).thenReturn(true);
        when(mappedFileQueue.getMappedFileByOffset(endOffset)).thenReturn(mappedFile);

        recovery.recover();

        verify(mappedFile).setInsertPosition((int) endOffset);
        // full trust: no scanning on the clean path
        verify(mappedFile, never()).setInsertOffset(anyLong());
        verify(commitLog, never()).select(anyLong());
    }

    @Test
    void cleanShutdownPositionsAcrossShardsAndFiles() {
        // end offset inside the second file of shard 3: min = 2 * 1048576
        long endOffset = 2 * 1024 * 1024L + 4096L;
        MappedFile mappedFile = mock(MappedFile.class);
        when(mappedFile.getMinOffset()).thenReturn(2 * 1024 * 1024L);
        when(queueProgress.getCommitOffset(3)).thenReturn(encode(endOffset) + 3);
        when(queueProgress.isShutdownSuccessfully()).thenReturn(true);
        when(mappedFileQueue.getMappedFileByOffset(endOffset)).thenReturn(mappedFile);
        when(commitLog.getShardId()).thenReturn(3);

        recovery.recover();

        verify(mappedFile).setInsertPosition(4096);
    }

    @Test
    void cleanShutdownHandlesFullFileBoundary() {
        // end offset == file size: position must stay fileSize so the next
        // insert rolls over to a new file (setInsertOffset would produce 0)
        long endOffset = 1024 * 1024L;
        MappedFile mappedFile = mock(MappedFile.class);
        when(mappedFile.getMinOffset()).thenReturn(0L);
        when(queueProgress.getCommitOffset(0)).thenReturn(encode(endOffset));
        when(queueProgress.isShutdownSuccessfully()).thenReturn(true);
        when(mappedFileQueue.getMappedFileByOffset(endOffset)).thenReturn(mappedFile);

        recovery.recover();

        verify(mappedFile).setInsertPosition(1024 * 1024);
    }

    @Test
    void crashFallsBackToScanInsteadOfTrustingCheckpoint() {
        long endOffset = 960L;
        MappedFile mappedFile = mock(MappedFile.class);
        when(mappedFile.getMinOffset()).thenReturn(0L);
        when(mappedFile.getMaxOffset()).thenReturn(2047L);
        when(queueProgress.getCommitOffset(0)).thenReturn(encode(endOffset));
        when(queueProgress.isShutdownSuccessfully()).thenReturn(false);
        when(mappedFileQueue.getMappedFiles()).thenReturn(List.of(mappedFile));
        when(commitLog.select(endOffset)).thenReturn(validMessage(100));

        recovery.recover();

        // scan path advances past the scanned record and writes the scanned position
        verify(commitLog).select(endOffset);
        verify(commitLog).select(endOffset + 100);
        verify(mappedFile).setInsertPosition((int) endOffset + 100);
        verify(mappedFileQueue).removeMappedFiles(anyList());
    }

    private MessageBO validMessage(int messageLength) {
        return MessageBO.builder()
            .status(MessageStatus.FOUND)
            .messageLength(messageLength)
            .build();
    }

    @Test
    void missingCheckpointFallsBackToLastThreeFiles() {
        MappedFile first = mock(MappedFile.class);
        MappedFile scanStart = mock(MappedFile.class);
        MappedFile third = mock(MappedFile.class);
        MappedFile fourth = mock(MappedFile.class);
        when(first.getMinOffset()).thenReturn(0L);
        when(first.getMaxOffset()).thenReturn(1023L);
        when(scanStart.getMinOffset()).thenReturn(1024L);
        when(scanStart.getMaxOffset()).thenReturn(2047L);
        when(third.getMinOffset()).thenReturn(2048L);
        when(third.getMaxOffset()).thenReturn(3071L);
        when(fourth.getMinOffset()).thenReturn(3072L);
        when(fourth.getMaxOffset()).thenReturn(4095L);

        when(queueProgress.getCommitOffset(0)).thenReturn(null);
        when(mappedFileQueue.size()).thenReturn(4);
        when(mappedFileQueue.getMappedFileByIndex(1)).thenReturn(scanStart);
        when(mappedFileQueue.getMappedFiles()).thenReturn(List.of(first, scanStart, third, fourth));

        recovery.recover();

        verify(commitLog).select(1024L);
        verify(scanStart).setInsertPosition(0);
        verify(first, never()).setInsertPosition(anyInt());
        verify(mappedFileQueue).removeMappedFiles(anyList());
    }

    @Test
    void missingMappedFileForCheckpointLogsAndSkipsPositioning() {
        long endOffset = 960L;
        when(queueProgress.getCommitOffset(0)).thenReturn(encode(endOffset));
        when(queueProgress.isShutdownSuccessfully()).thenReturn(true);
        when(mappedFileQueue.getMappedFileByOffset(endOffset)).thenReturn(null);

        assertDoesNotThrow(() -> recovery.recover());
    }
}
