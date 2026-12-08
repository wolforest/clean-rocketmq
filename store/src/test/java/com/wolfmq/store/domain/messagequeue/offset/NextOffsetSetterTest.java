package com.wolfmq.store.domain.messagequeue.offset;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.messagequeue.dto.DequeueRequest;
import com.wolfmq.common.domain.messagequeue.dto.DequeueResult;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NextOffsetSetterTest {
    private static final String TOPIC = "topic";
    private static final String GROUP = "group";
    private static final int QUEUE_ID = 0;

    @Mock
    private ConsumeQueueFacade consumeQueue;

    private NextOffsetSetter nextOffsetSetter;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        StoreConfig storeConfig = new StoreConfig();
        nextOffsetSetter = new NextOffsetSetter(storeConfig, consumeQueue);
    }

    @Test
    void set_ShouldReadOffsetsWithTopicName() {
        when(consumeQueue.existsQueue(TOPIC, QUEUE_ID)).thenReturn(true);
        when(consumeQueue.getMinOffset(TOPIC, QUEUE_ID)).thenReturn(5L);
        when(consumeQueue.getMaxOffset(TOPIC, QUEUE_ID)).thenReturn(5L);

        DequeueRequest request = createRequest(5L);
        DequeueResult result = DequeueResult.notFound();
        nextOffsetSetter.set(request, result);

        verify(consumeQueue).getMinOffset(TOPIC, QUEUE_ID);
        verify(consumeQueue).getMaxOffset(TOPIC, QUEUE_ID);
        verify(consumeQueue, never()).getMinOffset(GROUP, QUEUE_ID);
    }

    @Test
    void set_ShouldKeepRequestedOffsetWhenQueueIsEmpty() {
        when(consumeQueue.existsQueue(TOPIC, QUEUE_ID)).thenReturn(true);
        when(consumeQueue.getMinOffset(TOPIC, QUEUE_ID)).thenReturn(5L);
        when(consumeQueue.getMaxOffset(TOPIC, QUEUE_ID)).thenReturn(5L);

        DequeueRequest request = createRequest(5L);
        DequeueResult result = DequeueResult.notFound();
        nextOffsetSetter.set(request, result);

        assertEquals(MessageStatus.NO_MATCHED_MESSAGE, result.getStatus());
        assertEquals(5L, result.getNextOffset());
        assertEquals(5L, result.getMinOffset());
        assertEquals(5L, result.getMaxOffset());
    }

    @Test
    void set_ShouldSetNextOffsetAfterLastMessage() {
        when(consumeQueue.existsQueue(TOPIC, QUEUE_ID)).thenReturn(true);
        when(consumeQueue.getMinOffset(TOPIC, QUEUE_ID)).thenReturn(0L);
        when(consumeQueue.getMaxOffset(TOPIC, QUEUE_ID)).thenReturn(8L);

        MessageBO messageBO = new MessageBO();
        messageBO.setQueueOffset(7L);

        DequeueRequest request = createRequest(5L);
        DequeueResult result = DequeueResult.success(List.of(messageBO));
        nextOffsetSetter.set(request, result);

        assertEquals(8L, result.getNextOffset());
    }

    @Test
    void set_ShouldReportNoMatchedLogicQueueWhenQueueNotExists() {
        when(consumeQueue.existsQueue(TOPIC, QUEUE_ID)).thenReturn(false);

        DequeueRequest request = createRequest(5L);
        DequeueResult result = DequeueResult.notFound();
        nextOffsetSetter.set(request, result);

        assertEquals(MessageStatus.NO_MATCHED_LOGIC_QUEUE, result.getStatus());
    }

    private DequeueRequest createRequest(long offset) {
        return DequeueRequest.builder()
            .consumerGroup(GROUP)
            .topicName(TOPIC)
            .queueId(QUEUE_ID)
            .offset(offset)
            .build();
    }
}
