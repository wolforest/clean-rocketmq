package com.wolfmq.store.server.bootstrap;

import com.wolfmq.common.server.ServerScheduler;

import cn.coderule.common.arch.container.ApplicationContext;

import cn.coderule.common.arch.component.LifecycleManager;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.rpc.common.rpc.netty.NettyClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ComponentRegisterTest {
    protected ApplicationContext context = new ApplicationContext();


    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
    }

    @AfterEach
    void tearDown() {
    }

    @Test
    void execute_ShouldRegisterAllComponents() {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        context.register(storeConfig);
        context.register(mock(NettyClient.class));

        LifecycleManager manager = new ComponentRegister(context).register();
        assertNotNull(manager);
    }

    @Test
    void execute_ShouldRegisterStoreConfig() {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        context.register(storeConfig);
        context.register(mock(NettyClient.class));

        new ComponentRegister(context).register();

        StoreConfig retrievedConfig = context.getBean(StoreConfig.class);
        assertNotNull(retrievedConfig);
        assertEquals(storeConfig, retrievedConfig);
    }

    @Test
    void execute_ShouldRegisterScheduler() {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        context.register(storeConfig);
        context.register(mock(NettyClient.class));

        new ComponentRegister(context).register();

        assertNotNull(context.getBean(ServerScheduler.class));
    }

    @Test
    void registerRefusesTheUnwiredTransientPool() {
        StoreConfig storeConfig = ConfigMock.createStoreConfig(tempDir.toString());
        storeConfig.setEnableTransientPool(true);
        context.register(storeConfig);
        context.register(mock(NettyClient.class));

        assertThrows(IllegalStateException.class, () -> new ComponentRegister(context).register());
    }
}
