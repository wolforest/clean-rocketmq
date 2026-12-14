package com.wolfmq.store.domain.dispatcher;

import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.store.domain.commitlog.file.FileCommitLog;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.dispatcher.dispatch.CommitListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommitListenerTest {
    private FileCommitLog commitLog;
    private CommitHandlerManager handlerManager;
    private QueueProgress queueProgress;
    private CommitConfig commitConfig;

    @BeforeEach
    void setUp() {
        commitConfig = new CommitConfig();

        commitLog = mock(FileCommitLog.class);
        when(commitLog.getMinOffset()).thenReturn(0L);
        when(commitLog.getMaxOffset()).thenReturn(0L);
        when(commitLog.getOffsetCodec()).thenReturn(new OffsetCodec(1));
        when(commitLog.getCommitConfig()).thenReturn(commitConfig);

        queueProgress = mock(QueueProgress.class);
        handlerManager = new CommitHandlerManager(queueProgress);
    }

    private CommitListener createDispatcher() {
        return new CommitListener(handlerManager, commitLog, queueProgress);
    }

    @Test
    void testGetServiceName() {
        CommitListener dispatcher = createDispatcher();

        String serviceName = dispatcher.getServiceName();
        assertEquals("CommitListener-0", serviceName);
    }

    @Test
    void testGetDispatchedOffset_Initial() {
        CommitListener dispatcher = createDispatcher();

        assertEquals(0, dispatcher.getDispatchedOffset());
    }

    @Test
    void testSetDispatchedOffset() {
        CommitListener dispatcher = createDispatcher();

        dispatcher.setDispatchedOffset(1000);

        assertEquals(1000, dispatcher.getDispatchedOffset());
    }

    @Test
    void testIncreaseDispatchedOffset() {
        CommitListener dispatcher = createDispatcher();

        dispatcher.setDispatchedOffset(0);
        long newOffset = dispatcher.increaseDispatchedOffset(500);

        assertEquals(500, newOffset);
        assertEquals(500, dispatcher.getDispatchedOffset());
    }

    @Test
    void testIncreaseDispatchedOffset_Multiple() {
        CommitListener dispatcher = createDispatcher();

        dispatcher.setDispatchedOffset(0);
        dispatcher.increaseDispatchedOffset(100);
        long finalOffset = dispatcher.increaseDispatchedOffset(50);

        assertEquals(150, finalOffset);
        assertEquals(150, dispatcher.getDispatchedOffset());
    }

    @Test
    void testLifecycle() throws Exception {
        CommitListener dispatcher = createDispatcher();

        dispatcher.start();
        Thread.sleep(50);

        assertFalse(dispatcher.isStopped());

        dispatcher.shutdown();
        Thread.sleep(50);

        assertTrue(dispatcher.isStopped());
    }
}
