/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wolfmq.test.e2e.pubsub;

import cn.coderule.common.util.lang.ThreadUtil;
import com.wolfmq.test.e2e.ApiBaseTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.wolfmq.test.e2e.manager.ClientManager;
import com.wolfmq.test.e2e.manager.ConsumerManager;
import com.wolfmq.test.e2e.manager.GroupManager;
import com.wolfmq.test.e2e.manager.ProducerManager;
import com.wolfmq.test.e2e.manager.TopicManager;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.MessageListener;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.apache.rocketmq.client.apis.producer.SendReceipt;
import org.apache.rocketmq.logging.org.slf4j.Logger;
import org.apache.rocketmq.logging.org.slf4j.LoggerFactory;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;


@Test(groups = {"client"})
public class PubSubTest extends ApiBaseTest {
    private static final Logger LOG = LoggerFactory.getLogger(PubSubTest.class);
    private static final String TOPIC = TopicManager.createUniqueTopic();
    private static final String CONSUMER_GROUP = GroupManager.createUniqueGroup();
    private static final String MESSAGE_PREFIX = "MQT_";
    private static final String MESSAGE_BODY = "test message body: ";
    private static final int MESSAGE_COUNT = 100;
    private static final int CONSUME_TIMEOUT_SECONDS = 30;

    private PushConsumer consumer;
    private Producer producer;

    private final Set<String> messageIdSet = new HashSet<>();
    private final Set<String> consumedMessageIds = ConcurrentHashMap.newKeySet();
    private final CountDownLatch consumeLatch = new CountDownLatch(MESSAGE_COUNT);


    @BeforeMethod
    public void beforeMethod() {
        TopicManager.createTopic(TOPIC);
        GroupManager.createGroup(CONSUMER_GROUP);
        LOG.info("Created: topic {}, group {}", TOPIC, CONSUMER_GROUP);


        createProducer();
        startConsumer();
    }

    @AfterMethod
    public void afterMethod() {
        try {
            stopConsumer();
            stopProducer();
            TopicManager.deleteTopic(TOPIC);
            GroupManager.deleteGroup(CONSUMER_GROUP);
            LOG.info("Deleted: topic: {} group {}", TOPIC, CONSUMER_GROUP);
        } catch (Exception e) {
            LOG.error("PubSub afterMethod exception: ", e);
        }
    }

    @Test
    public void testSendOk() throws InterruptedException {
        if (producer == null) {
            LOG.error("Can not connect to Server, Skip Test.");
            return;
        }

        for (int i = 0; i < MESSAGE_COUNT; i++) {
            Message message = createMessage(i);

            try {
                SendReceipt sendReceipt = producer.send(message);
                Assert.assertNotNull(sendReceipt);

                String messageId = sendReceipt.getMessageId().toString();
                Assert.assertNotNull(messageId);

                messageIdSet.add(messageId);
                LOG.info("pub message: {}", sendReceipt);
            } catch (Throwable t) {
                LOG.error("Failed to send message: {}", i, t);
            }
        }

        boolean consumedAll = consumeLatch.await(CONSUME_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Assert.assertTrue(consumedAll,
            "consume unfinished, sent=" + messageIdSet.size() + ", consumed=" + consumedMessageIds.size());
        Assert.assertEquals(consumedMessageIds, messageIdSet);
    }

    private void createProducer() {
        producer = ProducerManager.buildProducer(TOPIC);
    }

    private void startConsumer() {
        LOG.info("create consumer");
        consumer = ConsumerManager.buildPushConsumer(CONSUMER_GROUP, createFilter(), createListener());
    }

    private Map<String, FilterExpression> createFilter() {
        FilterExpression expression = new FilterExpression("*");
        return Collections.singletonMap(TOPIC, expression);
    }

    private MessageListener createListener() {
        LOG.info("create consume listener");
        return message -> {
            LOG.info("Consume message={}", message);
            String messageId = message.getMessageId().toString();

            Assert.assertEquals(TOPIC, message.getTopic());

            if (consumedMessageIds.add(messageId)) {
                consumeLatch.countDown();
            }

            return ConsumeResult.SUCCESS;
        };
    }

    private void stopConsumer() throws IOException {
        if (consumer == null) {
            return;
        }

        // consumption is asserted via CountDownLatch in the test, keep a small grace for async acks
        ThreadUtil.sleep(1000);
        LOG.info("stop consumer");

        consumer.close();
    }

    private void stopProducer() throws IOException {
        if (producer == null) {
            return;
        }

        LOG.info("stop producer");
        producer.close();
    }



    private Message createMessage(int i) {
        return ClientManager.getProvider()
            .newMessageBuilder()
            .setTopic(TOPIC)
            .setKeys(MESSAGE_PREFIX + i)
            .setBody((MESSAGE_BODY + i).getBytes(StandardCharsets.UTF_8))
            .build();
    }

}
