package com.wolfmq.common.monitor.trace.utils;

public class TraceId {
    public static final String BROKER = "broker";
    public static final String STORE = "store";
    public static final String REGISTRY = "registry";

    public static final String BROKER_REGISTER = "broker.register";
    public static final String STORE_REGISTER = "store.register";

    // root of message spans, children:
    // msgId -> publish -> consume1 -> consumeN -> ack
    public static final String MESSAGE =  "message";
    public static final String TOPIC = "topic";
    public static final String CONSUMER_GROUP = "consumerGroup";
}
