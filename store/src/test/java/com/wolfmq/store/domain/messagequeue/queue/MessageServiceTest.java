package com.wolfmq.store.domain.messagequeue.queue;

import com.wolfmq.common.domain.consumer.consume.dto.MessageRequest;
import com.wolfmq.common.domain.consumer.consume.dto.MessageResult;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.consumequeue.QueueUnit;
import com.wolfmq.common.domain.message.utils.MessageInstance;
import com.wolfmq.common.domain.messagequeue.dto.DequeueResult;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.store.domain.commitlog.CommitLogFacade;
import com.wolfmq.store.domain.consumequeue.service.ConsumeQueueFacade;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageServiceTest {

    @Test
    void getMessageReturnsNotFoundWhenInvalid() {
        CommitLogFacade commitLog = mock(CommitLogFacade.class);
        ConsumeQueueFacade consumeQueueFacade = mock(ConsumeQueueFacade.class);
        MessageService service = new MessageService(commitLog, consumeQueueFacade);

        MessageBO invalid = MessageInstance.notFound();
        when(commitLog.select(7L)).thenReturn(invalid);

        MessageResult result = service.getMessage(MessageRequest.builder().offset(7L).build());
        assertFalse(result.isSuccess());
        assertEquals(invalid.getStatus(), result.getStatus());
    }

    @Test
    void getSkipsNullMessagesAndSetsStatus() {
        CommitLogFacade commitLog = mock(CommitLogFacade.class);
        ConsumeQueueFacade consumeQueueFacade = mock(ConsumeQueueFacade.class);
        MessageService service = new MessageService(commitLog, consumeQueueFacade);

        QueueUnit first = QueueUnit.builder()
            .commitOffset(10)
            .messageSize(5)
            .build();
        QueueUnit second = QueueUnit.builder()
            .commitOffset(20)
            .messageSize(7)
            .build();

        when(consumeQueueFacade.get("TOPIC_A", 0, 1, 2)).thenReturn(List.of(first, second));

        MessageBO message = MessageMock.createMessage("TOPIC_A", 0, 1);
        message.setStatus(MessageStatus.FOUND);
        message.setMessageLength(5);
        when(commitLog.select(10L, 5)).thenReturn(message);
        when(commitLog.select(20L, 7)).thenReturn(null);

        DequeueResult result = service.get("TOPIC_A", 0, 1, 2);

        assertEquals(1, result.countMessage());
        assertTrue(result.getMessageList().contains(message));
        assertEquals(MessageStatus.FOUND, result.getStatus());
    }
}
