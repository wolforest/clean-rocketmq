package com.wolfmq.common.monitor.context;

import java.io.Serializable;
import lombok.Getter;

@Getter
public final class Context implements Serializable {
    private static final byte DEFAULT_TRACE_FLAG = 0;
    // set by business, messageId in message queue
    // There is a TraceContext Map in a Tracer:
    // Map<traceId, TraceContext>
    private final String traceId;
    private final String parentId;
    private final byte traceFlag;

    // additional properties, may not be persistent
    private final Labels labels;

    public Context(String traceId) {
        this(null, traceId, DEFAULT_TRACE_FLAG);
    }

    public Context(String traceId, byte traceFlag) {
        this(null, traceId, traceFlag);
    }

    public Context(String parentId, String traceId) {
        this(parentId, traceId, DEFAULT_TRACE_FLAG);
    }

    public Context(String parentId, String traceId, byte traceFlag) {
        this.traceId = traceId;
        this.parentId = parentId;
        this.traceFlag = traceFlag;

        this.labels = new Labels();
    }

    public void labels(String... kvs) {
        labels.putPairs(kvs);
    }
}
