package com.wolfmq.test.integration;

import cn.coderule.common.arch.container.ApplicationContext;
import cn.coderule.common.arch.container.EventBus;
import cn.coderule.common.arch.component.Lifecycle;
import com.wolfmq.broker.domain.consumer.ConsumerBootstrap;
import com.wolfmq.broker.domain.producer.ProducerBootstrap;
import com.wolfmq.broker.domain.route.RouteBootstrap;
import com.wolfmq.broker.domain.timer.TimerBootstrap;
import com.wolfmq.broker.domain.transaction.TransactionBootstrap;
import com.wolfmq.broker.infra.store.StoreBootstrap;
import com.wolfmq.broker.infra.task.TaskBootstrap;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.rpc.registry.route.RouteLoader;
import java.nio.file.Path;
import java.util.List;

/**
 * the five broker domain bootstraps in the order ComponentRegister assembles
 * them (route, transaction, producer, timer, consumer), after the two infra
 * bootstraps a domain initialize() actually reads.
 *
 * <p>both store modes are switched off, so StoreBootstrap registers its five
 * facades with null delegates and touches no file; the registry address stays
 * non-blank (a RouteLoader must exist for RouteBootstrap) but nothing dials it
 * during initialize().
 */
public final class BrokerDomainHarness extends DomainHarness {

    private BrokerDomainHarness(ApplicationContext context, List<Lifecycle> chain) {
        super(context, chain);
    }

    public static BrokerDomainHarness create(Path rootDir) {
        ApplicationContext context = new ApplicationContext(ContextNamespace.APP);

        BrokerConfig brokerConfig = ConfigMock.createBrokerConfig();
        brokerConfig.setEnableEmbedStore(false);
        brokerConfig.setEnableRemoteStore(false);
        // non-blank so RouteBootstrap wires a RouteLoader; nothing connects to it during initialize()
        brokerConfig.setRegistryAddress("127.0.0.1:1");
        brokerConfig.setRootDir(rootDir.toAbsolutePath().toString());
        context.register(brokerConfig);
        // ReviveBootstrap subscribes its threads' work to the event bus
        context.register(new EventBus());
        // the registry client is only used from start() onwards, never in initialize()
        context.register(new RouteLoader(null));

        try {
            new StoreBootstrap(context).initialize();
            new TaskBootstrap(context).initialize();
        } catch (Exception e) {
            throw new IllegalStateException("infra bootstrap initialize() failed", e);
        }

        List<Lifecycle> chain = List.of(
            new RouteBootstrap(context),
            new TransactionBootstrap(context),
            new ProducerBootstrap(context),
            new TimerBootstrap(context),
            new ConsumerBootstrap(context)
        );
        return new BrokerDomainHarness(context, chain);
    }
}
