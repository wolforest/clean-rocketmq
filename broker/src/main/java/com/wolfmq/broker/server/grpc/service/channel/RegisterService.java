package com.wolfmq.broker.server.grpc.service.channel;

import apache.rocketmq.v2.ClientType;
import apache.rocketmq.v2.FilterExpression;
import apache.rocketmq.v2.Resource;
import apache.rocketmq.v2.Settings;
import apache.rocketmq.v2.SubscriptionEntry;
import com.wolfmq.broker.api.ConsumerController;
import com.wolfmq.broker.api.ProducerController;
import com.wolfmq.broker.api.RouteController;
import com.wolfmq.broker.api.TransactionController;
import com.wolfmq.rpc.common.grpc.channel.GrpcConverter;
import com.wolfmq.common.foundation.constant.MQVersion;
import com.wolfmq.common.domain.consumer.ConsumerInfo;
import com.wolfmq.common.foundation.constant.code.InvalidCode;
import com.wolfmq.common.foundation.constant.code.LanguageCode;
import com.wolfmq.common.domain.consumer.consume.constant.ConsumeStrategy;
import com.wolfmq.common.domain.consumer.consume.constant.ConsumeType;
import com.wolfmq.common.domain.message.enums.MessageModel;
import com.wolfmq.common.domain.message.enums.MessageType;
import com.wolfmq.common.server.broker.ClientChannelInfo;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.server.registry.heartbeat.SubscriptionData;
import com.wolfmq.rpc.broker.core.FilterAPI;
import com.wolfmq.common.foundation.exception.InvalidRequestException;
import com.wolfmq.rpc.common.grpc.channel.GrpcChannel;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;

public class RegisterService {
    private final ChannelManager channelManager;

    private ProducerController producerController;
    private ConsumerController consumerController;
    private TransactionController transactionController;
    private RouteController routeController;

    public RegisterService(ChannelManager channelManager) {
        this.channelManager = channelManager;
    }

    public void inject(
        RouteController routeController,
        ProducerController producerController,
        ConsumerController consumerController,
        TransactionController transactionController
    ) {
        this.routeController = routeController;
        this.producerController = producerController;
        this.consumerController = consumerController;
        this.transactionController = transactionController;
    }

    public GrpcChannel registerConsumer(RequestContext context, String consumerGroup, ClientType clientType, Settings settings, boolean updateSubscription) {
        ClientChannelInfo channelInfo = createChannelInfo(context);

        Set<SubscriptionData> subscriptionDataSet = buildSubscriptionDataSet(
            settings.getSubscription().getSubscriptionsList()
        );

        ConsumerInfo consumerInfo = ConsumerInfo.builder()
            .groupName(consumerGroup)
            .messageModel(MessageModel.CLUSTERING)
            .consumeType(buildConsumeType(clientType))
            .consumeStrategy(ConsumeStrategy.CONSUME_FROM_LAST_OFFSET)
            .channelInfo(channelInfo)
            .subscriptionSet(subscriptionDataSet)
            .enableNotification(false)
            .enableModification(updateSubscription)
            .build();

        consumerController.register(consumerInfo);

        return (GrpcChannel) channelInfo.getChannel();
    }

    public void registerProducer(RequestContext context, Settings settings) {
        for (Resource topic : settings.getPublishing().getTopicsList()) {
            String topicName = topic.getName();
            registerProducer(context, topicName);
        }
    }

    public GrpcChannel registerProducer(RequestContext context, String topicName) {
        ClientChannelInfo channelInfo = createChannelInfo(context);

        producerController.register(context, topicName, channelInfo);
        transactionSubscribe(context, topicName);

        return (GrpcChannel) channelInfo.getChannel();
    }

    private void transactionSubscribe(RequestContext context, String topicName) {
        MessageType messageType = routeController.getTopicType(topicName);
        if (!messageType.isTransaction()) {
            return;
        }

        transactionController.subscribe(context, topicName, topicName);
    }

    private ClientChannelInfo createChannelInfo(RequestContext context) {
        String clientId = context.getClientID();
        LanguageCode languageCode = LanguageCode.valueOf(context.getLanguage());
        GrpcChannel channel = channelManager.createChannel(context, clientId);
        int version = parseClientVersion(context.getClientVersion());

        return ClientChannelInfo.builder()
            .clientId(clientId)
            .channel(channel)
            .language(languageCode)
            .version(version)
            .lastUpdateTime(System.currentTimeMillis())
            .build();
    }

    private ConsumeType buildConsumeType(ClientType clientType) {
        return switch (clientType) {
            case SIMPLE_CONSUMER -> ConsumeType.CONSUME_ACTIVELY;
            case PUSH_CONSUMER -> ConsumeType.CONSUME_PASSIVELY;
            default -> throw new IllegalArgumentException(
                "Client type is not consumer, type: " + clientType);
        };
    }

    private Set<SubscriptionData> buildSubscriptionDataSet(List<SubscriptionEntry> subscriptionEntryList) {
        Set<SubscriptionData> subscriptionDataSet = new HashSet<>();
        for (SubscriptionEntry sub : subscriptionEntryList) {
            String topicName = sub.getTopic().getName();
            FilterExpression filterExpression = sub.getExpression();
            subscriptionDataSet.add(buildSubscriptionData(topicName, filterExpression));
        }
        return subscriptionDataSet;
    }

    private SubscriptionData buildSubscriptionData(String topicName, FilterExpression filterExpression) {
        String expression = filterExpression.getExpression();
        String expressionType = GrpcConverter.getInstance().buildExpressionType(filterExpression.getType());
        try {
            return FilterAPI.build(topicName, expression, expressionType);
        } catch (Exception e) {
            throw new InvalidRequestException(InvalidCode.ILLEGAL_FILTER_EXPRESSION, "expression format is not correct", e);
        }
    }

    private int parseClientVersion(String clientVersionStr) {
        int clientVersion = MQVersion.CURRENT_VERSION;
        if (StringUtils.isEmpty(clientVersionStr)) {
            return clientVersion;
        }

        try {
            String tmp = StringUtils.upperCase(clientVersionStr);
            clientVersion = MQVersion.Version.valueOf(tmp).ordinal();
        } catch (Exception ignored) {
        }

        return clientVersion;
    }
}
