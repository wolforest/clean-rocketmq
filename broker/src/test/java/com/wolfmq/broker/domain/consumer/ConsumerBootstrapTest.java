package com.wolfmq.broker.domain.consumer;

import cn.coderule.common.arch.container.ApplicationContext;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerBootstrapTest {
    private final ApplicationContext context = new ApplicationContext();


    private final ConsumerBootstrap bootstrap = new ConsumerBootstrap(context);

    @Test
    void testImplementsLifecycle() {
        assertInstanceOf(cn.coderule.common.arch.component.Lifecycle.class, bootstrap);
    }
}