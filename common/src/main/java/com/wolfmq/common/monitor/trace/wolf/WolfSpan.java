package com.wolfmq.common.monitor.trace.wolf;

import com.wolfmq.common.monitor.context.Labels;
import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.context.Context;
import com.wolfmq.common.monitor.trace.utils.Status;
import lombok.Setter;

public class WolfSpan implements Span {
    private static final String ERROR_PREFIX = "Span Error: ";
    private final Context context;

    private String spanId;
    private String spanName;
    private Labels labels;

    private Status status = Status.UNKNOWN;

    private String errorMessage;
    private Throwable error;

    public WolfSpan(Context context) {
        this.context = context;
        this.labels = new Labels();
    }

    @Override
    public Span spanId(String spanId) {
        this.spanId = spanId;
        return this;
    }

    @Override
    public Span attribute(String... kvs) {
        labels.putPairs(kvs);
        return this;
    }

    @Override
    public Context context() {
        return context;
    }

    @Override
    public boolean isRecording() {
        return false;
    }

    @Override
    public Span start(String spanName) {
        this.spanName = spanName;
        return this;
    }

    @Override
    public void end() {
        if (status == Status.UNKNOWN) {
            this.status = Status.UNSET;
        }
    }

    @Override
    public Span event(String eventName) {
        return null;
    }

    @Override
    public Span event(String eventName, String... kvs) {
        return null;
    }

    @Override
    public void success() {
        this.status = Status.OK;
        this.end();
    }

    @Override
    public void failure() {
        failure(defaultErrorMessage());
    }

    @Override
    public void failure(String error) {
        this.status = Status.ERROR;
        this.errorMessage = error;
        this.end();
    }

    @Override
    public void failure(Throwable t) {
        this.status = Status.ERROR;
        this.error = t;
        this.errorMessage = t.getMessage();
        this.end();
    }

    private String defaultErrorMessage() {
        return ERROR_PREFIX
            + "spanName=" + spanName
            + ", spanId=" + spanId
            + ", status=" + status;
    }
}
