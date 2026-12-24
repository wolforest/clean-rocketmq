package com.wolfmq.broker.server.grpc;

import cn.coderule.common.arch.container.ApplicationContext;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GrpcBootstrapTest {
    private final ApplicationContext context = new ApplicationContext();


    private final GrpcBootstrap bootstrap = new GrpcBootstrap(context);

    @Test
    void testImplementsLifecycle() {
        assertInstanceOf(cn.coderule.common.arch.component.Lifecycle.class, bootstrap);
    }
}