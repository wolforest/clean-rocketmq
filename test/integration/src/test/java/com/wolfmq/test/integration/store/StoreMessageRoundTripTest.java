package com.wolfmq.test.integration.store;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.consumer.ack.AckInfo;
import com.wolfmq.common.domain.consumer.ack.store.AckMessage;
import com.wolfmq.common.domain.consumer.consume.constant.ConsumeStrategy;
import com.wolfmq.common.domain.consumer.consume.dto.MessageRequest;
import com.wolfmq.common.domain.consumer.consume.dto.QueueRequest;
import com.wolfmq.common.domain.meta.service.TopicService;
import com.wolfmq.common.domain.meta.topic.Topic;
import com.wolfmq.common.domain.meta.topic.utils.KeyBuilder;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.enums.MessageStatus;
import com.wolfmq.common.domain.messagequeue.dto.DequeueRequest;
import com.wolfmq.common.domain.messagequeue.dto.DequeueResult;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueRequest;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.foundation.constant.ContextNamespace;
import com.wolfmq.common.server.broker.RequestContext;
import com.wolfmq.common.server.store.api.MQStore;
import com.wolfmq.common.testing.MessageMock;
import com.wolfmq.common.testing.QueueMock;
import com.wolfmq.test.integration.Await;
import com.wolfmq.test.integration.StoreProcess;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * a message through a booted store, link by link, the chain of
 * docs/project/design/store-domain-dependency-analysis.md §一:
 * topic -> enqueue -> commitlog -> dispatch -> consumequeue -> read.
 *
 * <p>one test per link, so a failure names the link that is broken. each test
 * works on a topic of its own, so the tests do not depend on their order.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StoreMessageRoundTripTest {

    private static final int QUEUE_ID = 0;
    private static final int MESSAGE_SIZE = 128;
    private static final long INVISIBLE_TIME = 30_000L;

    @TempDir
    static Path tempDir;

    private StoreProcess store;
    private StoreConfig storeConfig;
    private MQStore mqStore;
    private TopicService topicService;

    @BeforeAll
    void bootStore() throws Exception {
        store = StoreProcess.create(tempDir);
        store.initialize();
        store.start();
        storeConfig = store.storeConfig();
        mqStore = store.context().getBean(MQStore.class, ContextNamespace.API);
        topicService = store.context().getBean(TopicService.class);
    }

    @AfterAll
    void shutdownStore() throws Exception {
        store.shutdown();
    }

    /**
     * the write path: topic, enqueue service, commitlog - including the
     * CommitLogSynchronizer that MQBootstrap.start() injects
     */
    @Test
    void enqueue_ShouldAppendToTheCommitLog_AndTheMessage_ShouldBeReadableByCommitOffset() {
        String topic = newTopic();

        MessageBO sent = enqueue(topic);

        MessageBO read = mqStore.getMessage(
            MessageRequest.builder().offset(sent.getCommitOffset()).build()
        ).getMessage();

        assertNotNull(read, "the message is not readable at its commit offset");
        assertEquals(MessageStatus.FOUND, read.getStatus());
        assertArrayEquals(sent.getBody(), read.getBody());
    }

    /**
     * the dispatch path: the CommitListener reads the commitlog and the
     * ConsumeQueueCommitHandler indexes the message in the consume queue
     */
    @Test
    void dispatch_ShouldIndexTheMessageInTheConsumeQueue_SoItIsReadableByQueueOffset() {
        String topic = newTopic();
        MessageBO sent = enqueue(topic);

        Await.until("the consume queue max offset of " + topic + " reaching 1",
            () -> maxOffset(topic) >= 1);

        DequeueResult read = mqStore.get(DequeueRequest.builder()
            .topicName(topic)
            .queueId(QUEUE_ID)
            .offset(0)
            .num(1)
            .build());

        assertEquals(MessageStatus.FOUND, read.getStatus(),
            "the message is not indexed in the consume queue at offset 0");
        assertArrayEquals(sent.getBody(), read.getFirstMessage().getBody());
    }

    /**
     * the consume path: pop reads through the consume queue and records the
     * checkpoint; an ack is itself a message in the revive topic
     */
    @Test
    void dequeue_ShouldPopTheMessage_AndAck_ShouldBePersisted() {
        String topic = newTopic();
        String group = QueueMock.createGroup();
        MessageBO sent = enqueue(topic);
        Await.until("the consume queue max offset of " + topic + " reaching 1",
            () -> maxOffset(topic) >= 1);

        long acksBefore = maxOffset(reviveTopic());

        // a new group starts at the tail by default; start at the head to pop the message
        DequeueResult popped = mqStore.dequeue(DequeueRequest.builder()
            .topicName(topic)
            .consumerGroup(group)
            .queueId(QUEUE_ID)
            .num(1)
            .invisibleTime(INVISIBLE_TIME)
            .consumeStrategy(ConsumeStrategy.CONSUME_FROM_START)
            .build());

        assertEquals(MessageStatus.FOUND, popped.getStatus(),
            "the message was not popped");
        assertArrayEquals(sent.getBody(), popped.getFirstMessage().getBody());

        mqStore.ack(ackOf(topic, group, popped.getFirstMessage()));

        Await.until("the ack message reaching the revive topic",
            () -> maxOffset(reviveTopic()) >= acksBefore + 1);
    }

    private String newTopic() {
        String topic = QueueMock.createTopic();

        Topic topicConfig = new Topic();
        topicConfig.setTopicName(topic);
        topicConfig.setReadQueueNums(1);
        topicConfig.setWriteQueueNums(1);
        // putTopic only registers the topic in memory; saveTopic would also announce
        // it at a registry, which this store does not have
        topicService.putTopic(topicConfig);

        return topic;
    }

    /**
     * enqueues one message and returns it with the offsets the store assigned
     */
    private MessageBO enqueue(String topic) {
        MessageBO message = MessageMock.createMessage(topic, MESSAGE_SIZE, QUEUE_ID, -1);
        message.setQueueId(QUEUE_ID);

        EnqueueResult result = mqStore.enqueue(EnqueueRequest.create(message));
        assertTrue(result.isSuccess(), () -> "enqueue failed: " + result.getStatus());

        return message;
    }

    private long maxOffset(String topic) {
        return mqStore.getMaxOffset(QueueRequest.builder()
                .topicName(topic)
                .queueId(QUEUE_ID)
                .build()
        ).getMaxOffset();
    }

    private String reviveTopic() {
        return KeyBuilder.buildClusterReviveTopic(storeConfig.getCluster());
    }

    private AckMessage ackOf(String topic, String group, MessageBO message) {
        AckInfo ackInfo = AckInfo.builder()
            .topic(topic)
            .consumerGroup(group)
            .queueId(QUEUE_ID)
            .ackOffset(message.getQueueOffset())
            .startOffset(message.getQueueOffset())
            .popTime(System.currentTimeMillis())
            .brokerName(storeConfig.getGroup())
            .build();

        return AckMessage.builder()
            .requestContext(RequestContext.create())
            .ackInfo(ackInfo)
            .reviveQueueId(QUEUE_ID)
            .invisibleTime(INVISIBLE_TIME)
            .commitOffset(message.getCommitOffset())
            .build();
    }
}
