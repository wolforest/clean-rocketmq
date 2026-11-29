package com.wolfmq.broker.domain.producer;

import cn.coderule.common.convention.service.Lifecycle;
import cn.coderule.common.lang.concurrent.thread.pool.ThreadPoolFactory;
import cn.coderule.common.util.lang.string.StringUtil;
import cn.coderule.common.util.lang.collection.CollectionUtil;
import com.wolfmq.broker.domain.transaction.Transaction;
import com.wolfmq.common.config.server.BrokerConfig;
import com.wolfmq.common.domain.message.property.MessageConst;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueRequest;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.foundation.constant.code.InvalidCode;
import com.wolfmq.common.server.store.CleanupPolicy;
import com.wolfmq.common.domain.message.enums.MessageType;
import com.wolfmq.common.foundation.exception.InvalidParameterException;
import com.wolfmq.common.domain.messagequeue.MessageQueue;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.domain.meta.topic.Topic;
import com.wolfmq.common.domain.producer.ProduceContext;
import com.wolfmq.rpc.store.facade.MQFacade;
import com.wolfmq.rpc.store.facade.TopicFacade;
import com.wolfmq.common.domain.message.utils.CleanupUtils;
import com.wolfmq.common.domain.message.utils.MessageUtils;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;

/**
 * @renamed from MessageSender to EnqueueService
 */
@Slf4j
public class EnqueueService implements Lifecycle {
    private final BrokerConfig brokerConfig;
    private final ThreadPoolExecutor callbackExecutor;

    private final MQFacade MQStore;

    private final ProduceHookManager hookManager;
    private final QueueSelector queueSelector;
    private final TopicFacade topicStore;
    private final Transaction transaction;

    public EnqueueService(
        BrokerConfig brokerConfig,
        ProduceHookManager hookManager,
        QueueSelector queueSelector,
        MQFacade MQStore,
        TopicFacade topicStore,
        Transaction transaction
    ) {
        this.brokerConfig = brokerConfig;
        this.callbackExecutor = createExecutor();

        this.hookManager = hookManager;
        this.queueSelector = queueSelector;

        this.MQStore = MQStore;
        this.topicStore = topicStore;
        this.transaction = transaction;
    }

    /**
     * send message
     *
     * @todo static topic checking
     * @todo handle retry or DLQ
     * @param requestContext request context
     * @param messageBO message
     * @return future
     */
    public CompletableFuture<EnqueueResult> enqueue(RequestContext requestContext, MessageBO messageBO) {
        ProduceContext context = createContext(requestContext, messageBO);

        selectQueue(context);
        hookManager.preProduce(context);
        CompletableFuture<EnqueueResult> future = storeMessage(context);
        future.thenAcceptAsync(sendCallback(context), callbackExecutor);

        return future;
    }

    /**
     * send batch message
     *  - async send message one by one
     *  - combine send result
     *
     * @param context produce context
     * @return future
     */
    public CompletableFuture<List<EnqueueResult>> enqueue(RequestContext context, List<MessageBO> messageList) {
        if (CollectionUtil.isEmpty(messageList)) {
            return CompletableFuture.completedFuture(List.of());
        }

        List<CompletableFuture<EnqueueResult>> futureList = new ArrayList<>();
        for (MessageBO messageBO : messageList) {
            CompletableFuture<EnqueueResult> future = enqueue(context, messageBO);
            futureList.add(future);
        }

        return combineEnqueueResult(futureList);
    }

    @Override
    public void start() throws Exception {

    }

    @Override
    public void shutdown() throws Exception {
        this.callbackExecutor.shutdown();
    }

    private ThreadPoolExecutor createExecutor() {
        return ThreadPoolFactory.create(
            brokerConfig.getProducerThreadNum(),
            brokerConfig.getProducerThreadNum(),
            1,
            TimeUnit.MINUTES,
            "producer-thread-pool",
            brokerConfig.getProducerQueueCapacity()
        );
    }

    private CompletableFuture<List<EnqueueResult>> combineEnqueueResult(List<CompletableFuture<EnqueueResult>> futureList) {
        CompletableFuture<Void> all = CompletableFuture.allOf(futureList.toArray(new CompletableFuture[0]));
        return all.thenApply(v -> {
            List<EnqueueResult> resultList = new ArrayList<>();
            for (CompletableFuture<EnqueueResult> future : futureList) {
                addEnqueueResult(resultList, future);
            }
            return resultList;
        });
    }

    private void addEnqueueResult(List<EnqueueResult> resultList, CompletableFuture<EnqueueResult> future) {
        try {
            EnqueueResult enqueueResult = future.get();
            resultList.add(enqueueResult);
        } catch (Throwable t) {
            log.error("produce message error", t);
            resultList.add(EnqueueResult.failure());
        }
    }

    private ProduceContext createContext(RequestContext requestContext, MessageBO messageBO) {
        ProduceContext produceContext = ProduceContext.from(requestContext, messageBO);

        getTopic(produceContext);
        checkCleanupPolicy(produceContext);
        addMessageInfo(produceContext);
        initTransactionInfo(produceContext);

        return produceContext;
    }

    private CompletableFuture<EnqueueResult> storeMessage(ProduceContext context) {
        CompletableFuture<EnqueueResult> future;
        if (context.isPrepareMessage()) {
            future = transaction.prepare(context.getRequestContext(), context.getMessageBO());
        } else {
            EnqueueRequest request = EnqueueRequest.create(context.getMessageBO());
            future = MQStore.enqueueAsync(request);
        }

        return future;
    }

    private Consumer<EnqueueResult> sendCallback(ProduceContext context) {
        return result -> hookManager.postProduce(context);
    }

    private void selectQueue(ProduceContext produceContext) {
        RequestContext context = produceContext.getRequestContext();
        MessageBO message = produceContext.getMessageBO();

        MessageQueue messageQueue = queueSelector.select(context, message);
        //message.setQueueId(messageQueue.getQueueId());
        message.setQueueId(0);

        produceContext.setMessageQueue(messageQueue);
    }

    private void getTopic(ProduceContext produceContext) {
        String topicName = produceContext.getMessageBO().getTopic();
        Topic topic = topicStore.getTopic(topicName);
        if (topic == null) {
            throw new InvalidParameterException(InvalidCode.ILLEGAL_TOPIC, "Topic not exists");
        }

        produceContext.setTopic(topic);
    }

    private void checkCleanupPolicy(ProduceContext produceContext) {
        CleanupPolicy policy = CleanupUtils.getDeletePolicy(
            Optional.of(
                produceContext.getTopic()
            )
        );

        if (policy == CleanupPolicy.COMPACTION) {
            return;
        }

        MessageBO message = produceContext.getMessageBO();
        if (policy == CleanupPolicy.DELETE && StringUtil.isBlank(message.getKeys())) {
            throw new InvalidParameterException(
                InvalidCode.ILLEGAL_MESSAGE_PROPERTY_KEY, "required message key is missing"
            );
        }
    }

    private void setTagsCode(ProduceContext produceContext) {
        MessageBO message = produceContext.getMessageBO();
        Topic topic = produceContext.getTopic();

        long tagCode = MessageUtils.getTagsCode(topic.getTagMode(), message.getTags());
        message.setTagsCode(tagCode);
    }

    private void addMessageInfo(ProduceContext produceContext) {
        MessageBO message = produceContext.getMessageBO();

        setTagsCode(produceContext);
        message.setStoreHost(new InetSocketAddress(brokerConfig.getHost(), brokerConfig.getPort()));
        message.setClusterName(brokerConfig.getCluster());
    }

    private void initTransactionInfo(ProduceContext produceContext) {
        MessageBO message = produceContext.getMessageBO();
        String flag = message.getProperty(MessageConst.PROPERTY_TRANSACTION_PREPARED);
        boolean isPrepared = Boolean.parseBoolean(flag);

        if (isPrepared) {
            produceContext.setMsgType(MessageType.PREPARE);
        }
    }

}
