package com.wolfmq.test.integration;

import cn.coderule.common.arch.container.ApplicationContext;
import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.ServerScheduler;
import com.wolfmq.common.server.store.StoreState;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.domain.commitlog.CommitLogBootstrap;
import com.wolfmq.store.domain.consumequeue.ConsumeQueueBootstrap;
import com.wolfmq.store.domain.dispatcher.DispatcherBootstrap;
import com.wolfmq.store.domain.index.IndexBootstrap;
import com.wolfmq.store.domain.messagequeue.MQBootstrap;
import com.wolfmq.store.domain.meta.MetaBootstrap;
import com.wolfmq.store.domain.offset.OffsetBootstrap;
import com.wolfmq.store.domain.timer.TimerBootstrap;
import com.wolfmq.store.infra.file.AllocateMappedFileService;
import java.nio.file.Path;
import java.util.List;

/**
 * the eight store domain bootstraps in the order ComponentRegister assembles
 * them (offset, meta, commitlog, dispatcher, consumequeue, index, messagequeue,
 * timer), with only the T0 roots their initialize() phases need.
 *
 * <p>no NettyClient, no StoreRegister, no TransientPool: nothing in a domain
 * initialize() getBeans them, and no initialize() dials the registry, so the
 * chain boots hermetically against a temporary rootDir.
 */
public final class StoreDomainHarness extends DomainHarness {

    private StoreDomainHarness(ApplicationContext context, List<Lifecycle> chain) {
        super(context, chain);
    }

    public static StoreDomainHarness create(Path rootDir) {
        ApplicationContext context = new ApplicationContext(ContextNamespace.APP);

        // the T0 roots Store.initialize() registers before any bootstrap runs
        StoreConfig storeConfig = ConfigMock.createStoreConfig(rootDir.toAbsolutePath().toString());
        context.register(storeConfig);
        context.register(new StoreState());
        // OffsetBootstrap pulls both out of the context in its constructor
        context.register(new ServerScheduler(storeConfig), ServerScheduler.class);
        context.register(new AllocateMappedFileService(storeConfig));

        List<Lifecycle> chain = List.of(
            new OffsetBootstrap(context),
            new MetaBootstrap(context),
            new CommitLogBootstrap(context),
            new DispatcherBootstrap(context),
            new ConsumeQueueBootstrap(context),
            new IndexBootstrap(context),
            new MQBootstrap(context),
            new TimerBootstrap(context)
        );
        return new StoreDomainHarness(context, chain);
    }
}
