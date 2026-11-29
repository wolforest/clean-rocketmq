package com.wolfmq.store.domain.commitlog.flush.manager;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.store.domain.commitlog.file.flush.manager.EmptyFlushManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class EmptyFlushManagerTest {

    private EmptyFlushManager policy;

    @BeforeEach
    void setUp() {
        MappedFileQueue mappedFileQueue = mock(MappedFileQueue.class);
        policy = new EmptyFlushManager(mappedFileQueue);
    }

    @Test
    void testFlushReturnsSuccess() {
        InsertResult insertResult = mock(InsertResult.class);
        MessageBO messageBO = mock(MessageBO.class);

        EnqueueFuture result = policy.flush(insertResult, messageBO);

        assertNotNull(result);
    }

    @Test
    void testStartDoesNotThrow() {
        assertDoesNotThrow(() -> policy.start());
    }

    @Test
    void testShutdownDoesNotThrow() {
        assertDoesNotThrow(() -> policy.shutdown());
    }
}
