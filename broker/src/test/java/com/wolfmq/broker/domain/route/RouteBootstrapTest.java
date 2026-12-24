package com.wolfmq.broker.domain.route;

import cn.coderule.common.arch.container.ApplicationContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RouteBootstrapTest {
    private final ApplicationContext context = new ApplicationContext();


    private final RouteBootstrap bootstrap = new RouteBootstrap(context);

    @Test
    void testImplementsLifecycle() {
        assertInstanceOf(cn.coderule.common.arch.component.Lifecycle.class, bootstrap);
    }
}
