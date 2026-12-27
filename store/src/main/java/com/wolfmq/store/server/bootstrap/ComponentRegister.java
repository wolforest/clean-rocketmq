package com.wolfmq.store.server.bootstrap;

import cn.coderule.common.arch.container.ApplicationContext;
import cn.coderule.common.arch.event.EventBus;
import cn.coderule.common.arch.component.LifecycleManager;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.rpc.common.rpc.netty.NettyClient;
import com.wolfmq.store.domain.commitlog.CommitLogBootstrap;
import com.wolfmq.store.domain.consumequeue.ConsumeQueueBootstrap;
import com.wolfmq.store.domain.dispatcher.CommitHandlerManager;
import com.wolfmq.store.domain.dispatcher.DispatcherBootstrap;
import com.wolfmq.store.domain.index.IndexBootstrap;
import com.wolfmq.store.domain.messagequeue.MQBootstrap;
import com.wolfmq.store.domain.meta.MetaBootstrap;
import com.wolfmq.store.domain.offset.OffsetBootstrap;
import com.wolfmq.store.domain.timer.TimerBootstrap;
import com.wolfmq.common.server.ServerScheduler;
import com.wolfmq.store.infra.file.AllocateMappedFileService;
import com.wolfmq.store.server.ha.HABootstrap;
import com.wolfmq.store.server.rpc.RpcBootstrap;

public class ComponentRegister {
    private final LifecycleManager manager = new LifecycleManager();
    private final ApplicationContext context;

    public ComponentRegister(ApplicationContext context) {
        this.context = context;
    }

    public LifecycleManager register() {
        context.register(this);

        return this.execute();
    }

    public LifecycleManager execute() {
        registerLib();
        registerInfra();
        registerDomain();
        registerServer();

        return this.manager;
    }

    private void registerLib() {
        EventBus eventBus = new EventBus();
        context.register(eventBus);
    }

    private void registerInfra() {
        registerNettyClient();
        registerScheduler();
        registerMappedFileService();
        registerRegistry();
    }

    private void registerDomain() {
        registerOffset();
        registerMeta();
        registerCommitLog();
        registerCommitHandler();

        registerConsumeQueue();
        registerIndexService();
        // dispatchers must initialize after the queue/index recovery so the
        // recalibrated dispatched offset is read by the listeners
        registerDispatcher();

        registerMessageQueue();
        registerTimer();
    }

    private void registerServer() {
        registerRpc();
        registerHA();
    }

    private void registerNettyClient() {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        NettyClient component = new NettyClient(storeConfig.getRpcClient());
        context.register(component);
    }

    private void registerScheduler() {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        ServerScheduler scheduler = new ServerScheduler(storeConfig);

        manager.register(scheduler);
        context.register(scheduler, ServerScheduler.class);
    }

    private void registerOffset() {
        OffsetBootstrap offsetBootstrap = new OffsetBootstrap(context);
        manager.register(offsetBootstrap);
    }

    private void registerMeta() {
        MetaBootstrap component = new MetaBootstrap(context);
        manager.register(component);
    }

    private void registerCommitLog() {
        CommitLogBootstrap component = new CommitLogBootstrap(context);
        manager.register(component);
    }

    private void registerCommitHandler() {
        CommitHandlerManager handlerManager = new CommitHandlerManager();
        context.register(handlerManager);
    }

    private void registerDispatcher() {
        DispatcherBootstrap component = new DispatcherBootstrap(context);
        manager.register(component);
    }

    private void registerConsumeQueue() {
        ConsumeQueueBootstrap component = new ConsumeQueueBootstrap(context);
        manager.register(component);
    }

    private void registerMessageQueue() {
        MQBootstrap component = new MQBootstrap(context);
        manager.register(component);
    }

    private void registerIndexService() {
        IndexBootstrap component = new IndexBootstrap(context);
        manager.register(component);
    }

    private void registerTimer() {
        TimerBootstrap component = new TimerBootstrap(context);
        manager.register(component);
    }

    private void registerMappedFileService() {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        if (storeConfig.isEnableTransientPool()) {
            // the pool is not wired into any write path yet: MappedFile.insert writes mmap directly
            // and only advances writePosition, while the committer would copy the never-filled
            // writeCache over exactly those bytes and zero them out. Refuse the option until the
            // feature lands whole, instead of letting it corrupt the store silently.
            throw new IllegalStateException("enableTransientPool is not supported yet: "
                + "the transient pool has no write path, keep it disabled");
        }

        AllocateMappedFileService component = new AllocateMappedFileService(storeConfig, null);
        manager.register(component);
        context.register(component);
    }

    private void registerRegistry() {
        StoreConfig storeConfig = context.getBean(StoreConfig.class);
        NettyClient nettyClient = context.getBean(NettyClient.class);
        StoreRegister component = new StoreRegister(
            storeConfig, nettyClient,
            () -> context.getBean(TopicService.class)
        );

        manager.register(component);
        context.register(component);
    }

    private void registerRpc() {
        RpcBootstrap component = new RpcBootstrap(context);
        manager.register(component);
    }

    private void registerHA() {
        HABootstrap component = new HABootstrap(context);
        manager.register(component);
    }

}
