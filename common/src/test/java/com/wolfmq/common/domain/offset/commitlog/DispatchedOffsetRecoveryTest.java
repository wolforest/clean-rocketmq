package com.wolfmq.common.domain.offset.commitlog;

import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffsetManager;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class DispatchedOffsetRecoveryTest {

    @Test
    void recalibratesDispatchedOffsetToSlowestQueueRecordAndCommitOffset() {
        QueueOffsetManager queueOffsetManager = mock(QueueOffsetManager.class);
        QueueProgress queueProgress = mock(QueueProgress.class);
        when(queueOffsetManager.getMinCommitOffsets()).thenReturn(new long[] {100L, Long.MAX_VALUE, 300L});
        when(queueProgress.getCommitOffset(0)).thenReturn(200L);
        when(queueProgress.getCommitOffset(2)).thenReturn(250L);

        DispatchedOffsetRecovery recovery = new DispatchedOffsetRecovery(queueOffsetManager, queueProgress);
        recovery.recoverDispatchedOffset();

        verify(queueProgress).resetDispatchedOffset(0, 100L);
        verify(queueProgress).resetDispatchedOffset(2, 250L);
        verify(queueProgress, never()).resetDispatchedOffset(eq(1), anyLong());
        verify(queueProgress, never()).updateDispatchedOffset(anyInt(), anyLong());
    }

    @Test
    void fallsBackToQueueMinimumWhenShardCommitOffsetIsMissing() {
        QueueOffsetManager queueOffsetManager = mock(QueueOffsetManager.class);
        QueueProgress queueProgress = mock(QueueProgress.class);
        when(queueOffsetManager.getMinCommitOffsets()).thenReturn(new long[] {100L, Long.MAX_VALUE});
        when(queueProgress.getCommitOffset(0)).thenReturn(null);

        DispatchedOffsetRecovery recovery = new DispatchedOffsetRecovery(queueOffsetManager, queueProgress);
        recovery.recoverDispatchedOffset();

        verify(queueProgress).resetDispatchedOffset(0, 100L);
        verify(queueProgress, never()).resetDispatchedOffset(eq(1), anyLong());
        verify(queueProgress, never()).resetDispatchedOffset(eq(0), eq(0L));
    }
}
