package com.wolfmq.broker.domain.transaction.check.service;

import com.wolfmq.broker.domain.transaction.service.TransactionMessageService;
import com.wolfmq.common.config.business.TopicConfig;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.domain.meta.topic.Topic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiscardServiceTest {

    private TopicConfig topicConfig;
    private TransactionMessageService messageService;
    private DiscardService service;

    @BeforeEach
    void setUp() {
        BrokerConfig brokerConfig = mock(BrokerConfig.class);
        topicConfig = mock(TopicConfig.class);
        messageService = mock(TransactionMessageService.class);

        when(brokerConfig.getTopic()).thenReturn(topicConfig);
        when(topicConfig.getDiscardQueueNum()).thenReturn(4);
        when(messageService.getOrCreateDiscardTopic())
            .thenReturn(Topic.builder().topicName("DISCARD_TOPIC").build());

        service = new DiscardService(brokerConfig, messageService);
    }

    @Test
    void discard_enqueuesMessageWithCopiedFields() {
        SocketAddress bornHost = new InetSocketAddress("127.0.0.1", 10001);
        SocketAddress storeHost = new InetSocketAddress("127.0.0.1", 10002);
        Map<String, String> properties = new HashMap<>();
        properties.put("key", "value");

        MessageBO prepareMessage = MessageBO.builder()
            .storeGroup("store-a")
            .topic("origin-topic")
            .queueId(7)
            .body("test-body".getBytes(StandardCharsets.UTF_8))
            .flag(3)
            .tagsCode(42L)
            .sysFlag(5)
            .bornHost(bornHost)
            .bornTimestamp(1000L)
            .storeHost(storeHost)
            .storeTimestamp(2000L)
            .reconsumeTimes(2)
            .messageId("msg-1")
            .properties(properties)
            .build();

        when(messageService.enqueueMessage(any(MessageBO.class)))
            .thenReturn(EnqueueResult.builder().status(EnqueueStatus.PUT_OK).build());

        service.discard(prepareMessage);

        ArgumentCaptor<MessageBO> captor = ArgumentCaptor.forClass(MessageBO.class);
        verify(messageService).enqueueMessage(captor.capture());
        MessageBO discardMessage = captor.getValue();

        assertEquals("store-a", discardMessage.getStoreGroup());
        assertEquals("DISCARD_TOPIC", discardMessage.getTopic());
        assertArrayEquals(prepareMessage.getBody(), discardMessage.getBody());
        assertEquals(prepareMessage.getFlag(), discardMessage.getFlag());
        assertEquals(prepareMessage.getTagsCode(), discardMessage.getTagsCode());
        assertEquals(prepareMessage.getSysFlag(), discardMessage.getSysFlag());
        assertEquals(bornHost, discardMessage.getBornHost());
        assertEquals(prepareMessage.getBornTimestamp(), discardMessage.getBornTimestamp());
        assertEquals(storeHost, discardMessage.getStoreHost());
        assertEquals(prepareMessage.getStoreTimestamp(), discardMessage.getStoreTimestamp());
        assertEquals(prepareMessage.getReconsumeTimes(), discardMessage.getReconsumeTimes());
        assertEquals(prepareMessage.getMessageId(), discardMessage.getMessageId());
        assertEquals(properties, discardMessage.getProperties());
        assertFalse(discardMessage.isWaitStore());
    }

    @Test
    void discard_queueIdIsWithinConfiguredRange() {
        when(topicConfig.getDiscardQueueNum()).thenReturn(4);
        when(messageService.enqueueMessage(any(MessageBO.class)))
            .thenReturn(EnqueueResult.builder().status(EnqueueStatus.PUT_OK).build());

        service.discard(MessageBO.builder().build());

        ArgumentCaptor<MessageBO> captor = ArgumentCaptor.forClass(MessageBO.class);
        verify(messageService).enqueueMessage(captor.capture());
        int queueId = captor.getValue().getQueueId();

        assertTrue(queueId >= 0 && queueId < 4);
    }

    @Test
    void discard_enqueueFailure_doesNotThrow() {
        when(messageService.enqueueMessage(any(MessageBO.class)))
            .thenReturn(EnqueueResult.failure());

        assertDoesNotThrow(() -> service.discard(MessageBO.builder().build()));
        verify(messageService).enqueueMessage(any(MessageBO.class));
    }

    @Test
    void discard_topicLookupFails_doesNotThrowAndDoesNotEnqueue() {
        when(messageService.getOrCreateDiscardTopic())
            .thenThrow(new RuntimeException("topic store unavailable"));

        assertDoesNotThrow(() -> service.discard(MessageBO.builder().build()));
        verify(messageService, never()).enqueueMessage(any(MessageBO.class));
    }

    @Test
    void discard_enqueueThrows_doesNotThrow() {
        when(messageService.enqueueMessage(any(MessageBO.class)))
            .thenThrow(new RuntimeException("store unavailable"));

        assertDoesNotThrow(() -> service.discard(MessageBO.builder().build()));
    }
}
