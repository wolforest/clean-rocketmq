package com.wolfmq.common.config.network;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RpcServerConfigTest {

    @Test
    void testBuilder_defaultValues() {
        RpcServerConfig config = RpcServerConfig.builder().build();

        assertEquals("0.0.0.0", config.getAddress());
        assertEquals(0, config.getPort());
        assertEquals(1, config.getBossThreadNum());
        assertEquals(3, config.getWorkerThreadNum());
        assertEquals(8, config.getBusinessThreadNum());
        assertEquals(0, config.getCallbackThreadNum());
        assertFalse(config.isUseEpoll());
        assertEquals(256, config.getOnewaySemaphorePermits());
        assertEquals(64, config.getAsyncSemaphorePermits());
        assertEquals(120, config.getMaxChannelIdle());
        assertEquals(0, config.getSendBufferSize());
        assertEquals(0, config.getReceiveBufferSize());
        assertEquals(0, config.getWriteBufferHighWater());
        assertEquals(0, config.getWriteBufferLowWater());
        assertEquals(1024, config.getSocketBacklog());
        assertTrue(config.isEnableNettyPool());
        assertFalse(config.isEnableGracefullyShutdown());
        assertEquals(30_000, config.getShutdownWaitTime());
    }
}
