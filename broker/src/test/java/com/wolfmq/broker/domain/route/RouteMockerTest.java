package com.wolfmq.broker.domain.route;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.wolfmq.broker.infra.embed.EmbedTopicStore;
import com.wolfmq.common.config.business.TopicConfig;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.server.registry.route.RouteInfo;
import com.wolfmq.common.domain.meta.topic.Topic;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RouteMockerTest {

    @Mock
    private BrokerConfig brokerConfig;

    @Mock
    private TopicConfig topicConfig;

    @Mock
    private EmbedTopicStore topicStore;

    private RouteMocker routeMocker;
    private Logger routeMockerLogger;
    private Level originalLogLevel;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        when(brokerConfig.getGroup()).thenReturn("broker-a");
        when(brokerConfig.getCluster()).thenReturn("DefaultCluster");
        when(brokerConfig.getHost()).thenReturn("127.0.0.1");
        when(brokerConfig.getPort()).thenReturn(10911);
        when(brokerConfig.getGroupNo()).thenReturn(0L);
        when(topicConfig.getDefaultQueueNum()).thenReturn(8);
        when(topicConfig.isEnableAutoCreation()).thenReturn(true);

        routeMocker = new RouteMocker(brokerConfig, topicConfig, topicStore);

        routeMockerLogger = (Logger) LoggerFactory.getLogger(RouteMocker.class);
        originalLogLevel = routeMockerLogger.getLevel();
        routeMockerLogger.setLevel(Level.OFF);
    }

    @AfterEach
    void tearDown() {
        routeMockerLogger.setLevel(originalLogLevel);
    }

    @Test
    void testConstructor() {
        assertNotNull(routeMocker);
    }

    @Test
    void testGetRouteWithExistingTopic() {
        Topic topic = Topic.builder()
            .topicName("TestTopic")
            .readQueueNums(8)
            .writeQueueNums(8)
            .build();

        when(topicStore.getTopic("TestTopic")).thenReturn(topic);

        RouteInfo routeInfo = routeMocker.getRoute("TestTopic");

        assertNotNull(routeInfo);
        assertEquals("TestTopic", routeInfo.getTopicName());
        assertEquals(1, routeInfo.getQueueDatas().size());
        assertEquals(1, routeInfo.getBrokerDatas().size());
    }

    @Test
    void testGetRouteWithNonExistingTopicAutoCreate() {
        when(topicStore.getTopic("NewTopic")).thenReturn(null);
        when(topicConfig.isEnableAutoCreation()).thenReturn(true);

        RouteInfo routeInfo = routeMocker.getRoute("NewTopic");

        assertNotNull(routeInfo);
        verify(topicStore).saveTopic(any());
    }

    @Test
    void testGetRouteWithNonExistingTopicNoAutoCreate() {
        when(topicStore.getTopic("NewTopic")).thenReturn(null);
        when(topicConfig.isEnableAutoCreation()).thenReturn(false);

        RouteInfo routeInfo = routeMocker.getRoute("NewTopic");

        assertNotNull(routeInfo);
        // When auto-creation is disabled, should return empty route
        assertTrue(routeInfo.getQueueDatas().isEmpty());
    }

    @Test
    void getRoute_saveTopicFails_returnsEmptyRoute() {
        doThrow(new RuntimeException("Save failed")).when(topicStore).saveTopic(any());

        RouteInfo routeInfo = routeMocker.getRoute("MissingTopic");

        assertNotNull(routeInfo);
        assertNull(routeInfo.getTopicName());
        assertTrue(routeInfo.getQueueDatas().isEmpty());
        assertTrue(routeInfo.getBrokerDatas().isEmpty());
        verify(topicStore).saveTopic(any());
    }
}
