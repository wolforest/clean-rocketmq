package com.wolfmq.broker.api;

import com.wolfmq.broker.domain.route.BrokerTopicService;
import com.wolfmq.broker.domain.route.RouteService;
import com.wolfmq.broker.domain.route.SubscriptionService;
import com.wolfmq.common.domain.meta.topic.Topic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RouteControllerTest {

    private RouteController controller;
    private RouteService routeService;
    private BrokerTopicService topicService;
    private SubscriptionService subscriptionService;

    @BeforeEach
    void setUp() {
        routeService = mock(RouteService.class);
        topicService = mock(BrokerTopicService.class);
        subscriptionService = mock(SubscriptionService.class);
        controller = new RouteController(routeService, topicService, subscriptionService);
    }

    @Test
    void constructor_ShouldCreateController() {
        assertNotNull(controller);
    }

    @Test
    void getTopic_ShouldDelegateToTopicService() {
        Topic topic = new Topic();
        topic.setTopicName("test-topic");
        when(topicService.getTopic("test-topic")).thenReturn(topic);

        Topic result = controller.getTopic("test-topic");
        assertNotNull(result);
        assertEquals("test-topic", result.getTopicName());
    }
}
