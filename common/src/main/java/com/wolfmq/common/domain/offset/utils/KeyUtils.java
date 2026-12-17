package com.wolfmq.common.domain.offset.utils;

import com.wolfmq.common.foundation.constant.MQConstants;

public class KeyUtils {

    public static String buildQueueKey(String topic, int queueId) {
        return topic
            + MQConstants.KEY_SEPARATOR
            + queueId;
    }

    public static String buildQueueShardKey(String topic, int queueId, int shardId) {
        return buildQueueKey(topic, queueId)
            + MQConstants.KEY_SEPARATOR
            + shardId;
    }

    public static String pad2(int value) {
        return String.format("%02d", value);
    }
}
