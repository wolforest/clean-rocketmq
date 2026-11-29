package com.wolfmq.broker.domain.consumer.renew;


import cn.coderule.common.convention.container.ApplicationContext;

import cn.coderule.common.convention.service.Lifecycle;
import com.wolfmq.broker.domain.consumer.ack.InvisibleService;
import com.wolfmq.broker.domain.consumer.consumer.ConsumerManager;
import com.wolfmq.broker.infra.store.SubscriptionStore;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.domain.consumer.receipt.ReceiptHandler;

public class RenewBootstrap implements Lifecycle {
    private final ApplicationContext context;

    public RenewBootstrap(ApplicationContext context) {
        this.context = context;
    }

    private BrokerConfig brokerConfig;

    private RenewListener renewListener;
    private DefaultReceiptHandler receiptHandler;
    private RenewService renewService;

    @Override
    public void initialize() throws Exception {
        brokerConfig = context.getBean(BrokerConfig.class);

        initRenewListener();
        initReceiptHandler();
        initRenewService();
        initReceiptListener();
    }

    @Override
    public void start() throws Exception {
        renewService.start();
        receiptHandler.start();
    }

    /**
     * inject InvisibleService after AckBootstrap is initialized
     */
    public void inject(InvisibleService invisibleService) {
        renewListener.inject(invisibleService);
    }

    @Override
    public void shutdown() throws Exception {
        renewService.shutdown();
        receiptHandler.shutdown();
    }

    private void initRenewListener() {
        // InvisibleService is produced by AckBootstrap which is initialized after renew,
        // ConsumerBootstrap injects it into the listener to break the initialization cycle
        renewListener = new RenewListener();
    }

    private void initReceiptHandler() {
        receiptHandler = new DefaultReceiptHandler(brokerConfig, renewListener);
        context.register(receiptHandler, ReceiptHandler.class);
    }

    private void initRenewService() throws Exception {
        renewService = new RenewService(
            brokerConfig,
            receiptHandler,
            renewListener,
            context.getBean(ConsumerManager.class),
            context.getBean(SubscriptionStore.class)
        );

        renewService.initialize();
    }

    private void initReceiptListener() {
        ReceiptListener receiptListener = new ReceiptListener(receiptHandler);

        ConsumerManager register = context.getBean(ConsumerManager.class);
        register.addListener(receiptListener);
    }

}
