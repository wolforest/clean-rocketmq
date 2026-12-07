package com.wolfmq.broker.domain.consumer.pop;

import com.wolfmq.broker.domain.consumer.consumer.ConsumerManager;
import com.wolfmq.common.config.business.MessageConfig;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.foundation.exception.InvalidRequestException;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.server.registry.heartbeat.SubscriptionData;
import com.wolfmq.common.domain.consumer.consume.pop.PopContext;
import com.wolfmq.common.domain.consumer.consume.pop.PopRequest;
import com.wolfmq.common.domain.meta.subscription.SubscriptionGroup;
import com.wolfmq.common.domain.meta.topic.Topic;
import com.wolfmq.rpc.store.facade.SubscriptionFacade;
import com.wolfmq.rpc.store.facade.TopicFacade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContextBuilderTest {

    @Mock
    private BrokerConfig brokerConfig;

    @Mock
    private ConsumerManager consumerManager;

    @Mock
    private TopicFacade topicFacade;

    @Mock
    private SubscriptionFacade subscriptionFacade;

    private ContextBuilder contextBuilder;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        MessageConfig messageConfig = new MessageConfig();
        messageConfig.setPopRetryProbability(50);
        when(brokerConfig.getMessage()).thenReturn(messageConfig);
        contextBuilder = new ContextBuilder(brokerConfig, consumerManager, topicFacade, subscriptionFacade);
    }

    @Test
    void testBuildValidContext() {
        String topicName = "TestTopic";
        String consumerGroup = "testGroup";
        String retryTopicName = "%RETRY%" + consumerGroup + "_" + topicName;

        PopRequest request = createPopRequest(topicName, consumerGroup);

        Topic topic = Topic.builder()
            .topicName(topicName)
            .readQueueNums(8)
            .writeQueueNums(8)
            .perm(6)
            .build();

        Topic retryTopic = Topic.builder()
            .topicName(retryTopicName)
            .readQueueNums(1)
            .writeQueueNums(1)
            .perm(6)
            .build();

        SubscriptionGroup subscriptionGroup = SubscriptionGroup.builder()
            .groupName(consumerGroup)
            .consumeEnable(true)
            .build();

        when(topicFacade.getTopic(anyString())).thenReturn(null);
        when(topicFacade.getTopic(topicName)).thenReturn(topic);
        when(topicFacade.getTopic(retryTopicName)).thenReturn(retryTopic);
        when(subscriptionFacade.getGroup(topicName, consumerGroup)).thenReturn(subscriptionGroup);

        PopContext context = contextBuilder.build(request);

        assertNotNull(context);
        assertEquals(topic, context.getTopic());
    }

    @Test
    void testBuildTopicNotExists() {
        String topicName = "NonExistentTopic";
        String consumerGroup = "testGroup";

        PopRequest request = createPopRequest(topicName, consumerGroup);

        when(topicFacade.getTopic(topicName)).thenReturn(null);

        assertThrows(InvalidRequestException.class, () -> contextBuilder.build(request));
    }

    @Test
    void testBuildTopicNotReadable() {
        String topicName = "TestTopic";
        String consumerGroup = "testGroup";

        PopRequest request = createPopRequest(topicName, consumerGroup);

        Topic topic = Topic.builder()
            .topicName(topicName)
            .perm(0)
            .build();

        when(topicFacade.getTopic(topicName)).thenReturn(topic);

        assertThrows(InvalidRequestException.class, () -> contextBuilder.build(request));
    }

    @Test
    void testBuildSubscriptionGroupNotExists() {
        String topicName = "TestTopic";
        String consumerGroup = "testGroup";

        PopRequest request = createPopRequest(topicName, consumerGroup);

        Topic topic = Topic.builder()
            .topicName(topicName)
            .readQueueNums(8)
            .writeQueueNums(8)
            .perm(6)
            .build();

        when(topicFacade.getTopic(topicName)).thenReturn(topic);
        when(subscriptionFacade.getGroup(topicName, consumerGroup)).thenReturn(null);

        assertThrows(InvalidRequestException.class, () -> contextBuilder.build(request));
    }

    @Test
    void testBuildSubscriptionGroupNotConsumable() {
        String topicName = "TestTopic";
        String consumerGroup = "testGroup";

        PopRequest request = createPopRequest(topicName, consumerGroup);

        Topic topic = Topic.builder()
            .topicName(topicName)
            .readQueueNums(8)
            .writeQueueNums(8)
            .perm(6)
            .build();

        SubscriptionGroup subscriptionGroup = SubscriptionGroup.builder()
            .groupName(consumerGroup)
            .consumeEnable(false)
            .build();

        when(topicFacade.getTopic(topicName)).thenReturn(topic);
        when(subscriptionFacade.getGroup(topicName, consumerGroup)).thenReturn(subscriptionGroup);

        assertThrows(InvalidRequestException.class, () -> contextBuilder.build(request));
    }

    @Test
    void testBuildWithMissingRetryTopicShouldNotThrow() {
        // take the retry branch on every request
        MessageConfig messageConfig = new MessageConfig();
        messageConfig.setPopRetryProbability(100);
        when(brokerConfig.getMessage()).thenReturn(messageConfig);

        String topicName = "TestTopic";
        String consumerGroup = "testGroup";
        String retryTopicName = "%RETRY%" + consumerGroup + "_" + topicName;

        PopRequest request = createPopRequest(topicName, consumerGroup);

        Topic topic = Topic.builder()
            .topicName(topicName)
            .readQueueNums(8)
            .writeQueueNums(8)
            .perm(6)
            .build();

        SubscriptionGroup subscriptionGroup = SubscriptionGroup.builder()
            .groupName(consumerGroup)
            .consumeEnable(true)
            .build();

        when(topicFacade.getTopic(topicName)).thenReturn(topic);
        // the pop retry topic does not exist in store
        when(topicFacade.getTopic(retryTopicName)).thenReturn(null);
        when(subscriptionFacade.getGroup(topicName, consumerGroup)).thenReturn(subscriptionGroup);

        assertDoesNotThrow(() -> {
            for (int i = 0; i < 10; i++) {
                contextBuilder.build(request);
            }
        });
    }

    private PopRequest createPopRequest(String topicName, String consumerGroup) {
        SubscriptionData subscriptionData = new SubscriptionData();
        subscriptionData.setTopic(topicName);
        subscriptionData.setSubString("*");

        return PopRequest.builder()
            .topicName(topicName)
            .consumerGroup(consumerGroup)
            .subscriptionData(subscriptionData)
            .requestContext(RequestContext.builder().build())
            .build();
    }
}
