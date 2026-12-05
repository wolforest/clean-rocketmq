package com.wolfmq.common.monitor.trace.utils;

import com.wolfmq.common.monitor.context.Context;
import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.Tracer;

public class TracerDemo {
    static void main() {
        Context root = new Context(TraceId.BROKER);
        Tracer.instance().inject(root);

        Span mod1 = Tracer.instance().start("module1", TraceId.BROKER);
    }

}
