package com.wolfmq.common.domain.offset.utils;

import cn.coderule.common.lang.type.Pair;
import cn.coderule.common.lang.type.Tuple;
import com.wolfmq.common.foundation.constant.MQConstants;

public class KeyUtils {

    public static String buildQueueKey(String topic, int queueId) {
        return topic
            + MQConstants.KEY_SEPARATOR
            + queueId;
    }

    public static Pair<String, Integer> parseQueueKey(String key) {
        String[] parts = splitKey(key, 2);
        return Pair.of(parts[0], parseInt(parts[1], key));
    }

    public static String buildQueueShardKey(String topic, int queueId, int shardId) {
        return buildQueueKey(topic, queueId)
            + MQConstants.KEY_SEPARATOR
            + shardId;
    }

    public static Tuple<String, Integer, Integer> parseQueueShardKey(String key) {
        String[] parts = splitKey(key, 3);
        return Tuple.of(parts[0], parseInt(parts[1], key), parseInt(parts[2], key));
    }

    private static String[] splitKey(String key, int expectedParts) {
        if (null == key) {
            throw new IllegalArgumentException("queue key is null");
        }

        String[] parts = key.split(MQConstants.KEY_SEPARATOR);
        if (parts.length != expectedParts) {
            throw new IllegalArgumentException(
                "invalid queue key: " + key
                    + ", expected " + expectedParts
                    + " parts but got " + parts.length
            );
        }

        return parts;
    }

    private static int parseInt(String value, String key) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid number in queue key: " + key, e);
        }
    }

    public static String pad2(int value) {
        return String.format("%02d", value);
    }
}
