package com.wolfmq.common.domain.consumer.consume.pop;

import com.wolfmq.common.foundation.constant.MQConstants;
import com.wolfmq.common.domain.meta.topic.utils.TopicValidator;

/**
 *
 * @renamed from PopAckConstants to PopConstants
 */
public class PopConstants {
    public static long ackTimeInterval = 1000;
    public static final long SECOND = 1000;

    public static long lockTime = 5000;
    public static int retryQueueNum = 1;

    public static final String REVIVE_GROUP = MQConstants.CID_RMQ_SYS_PREFIX + "REVIVE_GROUP";
    public static final String LOCAL_HOST = "127.0.0.1";
    public static final String REVIVE_TOPIC = TopicValidator.SYSTEM_TOPIC_PREFIX + "REVIVE_LOG_";
    public static final String CK_TAG = "ck";
    public static final String ACK_TAG = "ack";
    public static final String BATCH_ACK_TAG = "bAck";
    public static final String SPLIT = "@";

    public static boolean isStartWithRevivePrefix(String topicName) {
        return topicName != null && topicName.startsWith(REVIVE_TOPIC);
    }
}
