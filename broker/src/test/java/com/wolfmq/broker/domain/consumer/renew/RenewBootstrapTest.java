package com.wolfmq.broker.domain.consumer.renew;

import cn.coderule.common.arch.container.ApplicationContext;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RenewBootstrapTest {
    private final ApplicationContext context = new ApplicationContext();


    private final RenewBootstrap bootstrap = new RenewBootstrap(context);

    @Test
    void testImplementsLifecycle() {
        assertInstanceOf(cn.coderule.common.arch.component.Lifecycle.class, bootstrap);
    }
}