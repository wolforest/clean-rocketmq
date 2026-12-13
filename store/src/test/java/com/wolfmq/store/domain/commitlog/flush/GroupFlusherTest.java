package com.wolfmq.store.domain.commitlog.flush;

import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.store.domain.commitlog.file.flush.flusher.GroupFlusher;
import com.wolfmq.store.domain.commitlog.vo.GroupCommitRequest;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupFlusherTest {
    private FileCommitLog commitLog;
    private MappedFileQueue fileQueue;
    private QueueProgress queueProgress;

    @BeforeEach
    void setUp() {
        commitLog = mock(FileCommitLog.class);
        fileQueue = mock(MappedFileQueue.class);
        queueProgress = mock(QueueProgress.class);
        when(commitLog.getMappedFileQueue()).thenReturn(fileQueue);
        // the encoded offset equals the raw one
        when(commitLog.getOffsetCodec()).thenReturn(new OffsetCodec(0, 1));
    }

    @Test
    void testKeepsFlushingUntilWatermarkCoversRequest() throws Exception {
        // the watermark reaches the record only on the third flush
        AtomicLong flushPosition = new AtomicLong();
        AtomicInteger flushTimes = new AtomicInteger();
        when(fileQueue.getFlushPosition()).thenAnswer(invocation -> flushPosition.get());
        doAnswer(invocation -> {
            if (flushTimes.incrementAndGet() >= 3) {
                flushPosition.set(200L);
            }
            return true;
        }).when(fileQueue).flush(0);

        GroupFlusher flusher = new GroupFlusher(commitLog, queueProgress);

        flusher.start();
        try {
            GroupCommitRequest request = createRequest(100L, 200L);
            flusher.addRequest(request);

            assertEquals(EnqueueStatus.PUT_OK, request.future().get(5, TimeUnit.SECONDS));
            verify(fileQueue, atLeast(3)).flush(0);
        } finally {
            flusher.shutdown();
        }
    }

    @Test
    void testCheckpointStaysAtFlushedPositionWhenRequestTimesOut() throws Exception {
        // the watermark never moves: the record never reaches the disk
        when(fileQueue.getFlushPosition()).thenReturn(100L);

        GroupFlusher flusher = new GroupFlusher(commitLog, queueProgress);

        flusher.start();
        try {
            GroupCommitRequest request = createRequest(100L, 200L);
            flusher.addRequest(request);

            assertEquals(EnqueueStatus.FLUSH_DISK_TIMEOUT, request.future().get(10, TimeUnit.SECONDS));

            // the checkpoint is the position on disk, the record which timed out is not part
            // of it; it is written after the request is woken up
            verify(queueProgress, timeout(2000).atLeastOnce()).updateCommitOffset(100L);
            verify(queueProgress, never()).updateCommitOffset(200L);
        } finally {
            flusher.shutdown();
        }
    }

    @Test
    void testCheckpointFollowsFlushedPositionWithoutRequests() throws Exception {
        // a record appended by the replication path never passes the flush manager
        when(fileQueue.getFlushPosition()).thenReturn(300L);

        GroupFlusher flusher = new GroupFlusher(commitLog, queueProgress);

        flusher.start();
        try {
            verify(queueProgress, timeout(2000).atLeastOnce()).updateCommitOffset(300L);
        } finally {
            flusher.shutdown();
        }
    }

    private GroupCommitRequest createRequest(long offset, long nextOffset) {
        return GroupCommitRequest.builder()
            .offset(offset)
            .nextOffset(nextOffset)
            .deadLine(System.nanoTime() + TimeUnit.SECONDS.toNanos(5))
            .build();
    }
}
