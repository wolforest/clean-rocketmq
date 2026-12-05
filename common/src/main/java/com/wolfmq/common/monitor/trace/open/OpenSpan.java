package com.wolfmq.common.monitor.trace.open;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.context.Context;

public class OpenSpan implements Span {
    @Override
    public Context context() {
        return null;
    }

    @Override
    public boolean isRecording() {
        return false;
    }

    @Override
    public Span start(String spanName) {
        return null;
    }

    @Override
    public void end() {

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
    public Span attribute(String... keyAndValue) {
        return null;
    }

    @Override
    public void success() {

    }

    @Override
    public void failure() {

    }

    @Override
    public void failure(String error) {

    }

    @Override
    public void failure(Throwable t) {

    }
}
