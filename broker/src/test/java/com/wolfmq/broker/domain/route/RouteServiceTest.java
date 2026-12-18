package com.wolfmq.broker.domain.route;

import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.foundation.exception.InvalidConfigException;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.rpc.registry.route.RouteLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class RouteServiceTest {

    @Test
    void testConstructorThrowsWhenBothNull() {
        BrokerConfig brokerConfig = mock(BrokerConfig.class);
        assertThrows(InvalidConfigException.class,
            () -> new RouteService(brokerConfig, null, null));
    }

    @Test
    void testGetWithRouteInfoNull() {
        BrokerConfig brokerConfig = mock(BrokerConfig.class);
        RouteLoader routeLoader = mock(RouteLoader.class);
        when(routeLoader.getRoute(anyString())).thenReturn(null);

        RouteService service = new RouteService(brokerConfig, routeLoader, null);
        RequestContext context = mock(RequestContext.class);
        assertNull(service.get(context, "topic"));
    }

    @Test
    void testGetQueueViewReturnsNullWhenRouteNull() {
        BrokerConfig brokerConfig = mock(BrokerConfig.class);
        RouteLoader routeLoader = mock(RouteLoader.class);
        when(routeLoader.getRoute(anyString())).thenReturn(null);

        RouteService service = new RouteService(brokerConfig, routeLoader, null);
        RequestContext context = mock(RequestContext.class);
        assertNull(service.getQueueView(context, "topic"));
    }
}
