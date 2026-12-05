package com.wolfmq.common.monitor.trace;

import com.wolfmq.common.monitor.context.Context;

public interface Span {
    Context context();
    boolean isRecording();

    // start & end
    Span start(String spanName);
    void end();

    Span event(String eventName);
    Span event(String eventName, String... kvs);

    void success();
    void failure();
    void failure(String error);
    void failure(Throwable t);

    // attribute and error
    Span attribute(String... keyAndValue);
    default Span spanId(String spanId) {
        return this;
    }
}
