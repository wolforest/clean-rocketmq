package com.wolfmq.common.monitor.context;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class ContextPropagator {
    private final ConcurrentMap<String, Context> contexts;
    private Context currentContext;

    public ContextPropagator() {
        this.contexts = new ConcurrentHashMap<>();
    }

    public void register(Context context) {
        contexts.put(context.getTraceId(), context);
    }

    public void unregister(Context context) {
        contexts.remove(context.getTraceId());
    }

    public void unregister(String traceId) {
        contexts.remove(traceId);
    }

    public Context getCurrent() {
        return currentContext;
    }

    public void setCurrent(Context context) {
        currentContext = context;
    }

    public Context getByTraceId(String traceId) {
        Context context = contexts.get(traceId);
        this.currentContext = context;

        return context;
    }
}
