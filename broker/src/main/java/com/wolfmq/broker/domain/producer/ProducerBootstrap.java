package com.wolfmq.broker.domain.producer;

import com.wolfmq.common.foundation.constant.ContextNamespace;

import cn.coderule.common.convention.container.ApplicationContext;

import com.wolfmq.broker.api.ProducerController;
import cn.coderule.common.convention.service.Lifecycle;
import com.wolfmq.broker.domain.route.RouteService;
import com.wolfmq.broker.domain.transaction.Transaction;
import com.wolfmq.broker.infra.store.MQStore;
import com.wolfmq.broker.infra.store.TopicStore;
import com.wolfmq.common.config.server.BrokerConfig;

public class ProducerBootstrap implements Lifecycle {
    private final ApplicationContext context;

    public ProducerBootstrap(ApplicationContext context) {
        this.context = context;
    }

    private BrokerConfig brokerConfig;
    private EnqueueService enqueueService;

    @Override
    public void initialize() throws Exception {
        this.brokerConfig = context.getBean(BrokerConfig.class);

        initMessageSender();

        ProducerManager producerManager = new ProducerManager(brokerConfig);
        context.register(producerManager);

        Producer producer = new Producer(enqueueService, producerManager);
        ProducerController controller = new ProducerController(brokerConfig, producer);
        context.register(controller, ContextNamespace.API);
    }

    @Override
    public void start() throws Exception {
        enqueueService.start();
    }

    @Override
    public void shutdown() throws Exception {
        enqueueService.shutdown();
    }

    private void initMessageSender() {
        ProduceHookManager hookManager = new ProduceHookManager();
        context.register(hookManager);

        RouteService routeService = context.getBean(RouteService.class);
        QueueSelector queueSelector = new QueueSelector(routeService);
        context.register(queueSelector);

        MQStore messageStore = context.getBean(MQStore.class);
        TopicStore topicStore = context.getBean(TopicStore.class);
        Transaction transaction = context.getBean(Transaction.class);

        this.enqueueService = new EnqueueService(
            brokerConfig,
            hookManager,
            queueSelector,
            messageStore,
            topicStore,
            transaction
        );
    }


}
