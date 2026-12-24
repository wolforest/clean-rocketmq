package com.wolfmq.broker.domain.consumer.ack;

import cn.coderule.common.arch.container.ApplicationContext;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AckBootstrapTest {
    private final ApplicationContext context = new ApplicationContext();


    private final AckBootstrap bootstrap = new AckBootstrap(context);

    @Test
    void testImplementsLifecycle() {
        assertInstanceOf(cn.coderule.common.arch.component.Lifecycle.class, bootstrap);
    }

    @Test
    void testStartDoesNotThrow() {
        assertDoesNotThrow(() -> bootstrap.start());
    }

    @Test
    void testShutdownDoesNotThrow() {
        assertDoesNotThrow(() -> bootstrap.shutdown());
    }
}