package com.wolfmq.common.monitor.trace.demo;

import com.wolfmq.common.monitor.trace.Span;
import com.wolfmq.common.monitor.trace.Tracer;
import com.wolfmq.common.monitor.trace.export.FileSpanExporter;
import com.wolfmq.common.monitor.trace.export.InMemorySpanExporter;
import com.wolfmq.common.monitor.trace.export.SpanData;
import com.wolfmq.common.monitor.trace.wolf.WolfTracer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * One message's life, split across three tracers that stand in for three processes.
 * The only thing that crosses from one to the next is the carrier string.
 */
public class SpanDemo {

    /** Stands for the stored message property {@code TRACE_CONTEXT}. */
    private static final String TRACE_CONTEXT = "TRACE_CONTEXT";

    public static void main(String[] args) throws Exception {
        InMemorySpanExporter clientSpans = new InMemorySpanExporter();
        InMemorySpanExporter brokerSpans = new InMemorySpanExporter();
        InMemorySpanExporter consumerSpans = new InMemorySpanExporter();
        Path traceFile = Path.of(System.getProperty("java.io.tmpdir"), "wolfmq-trace-demo.log");

        Tracer client = new WolfTracer(clientSpans);
        FileSpanExporter file = new FileSpanExporter(traceFile);
        Tracer broker = new WolfTracer(brokerSpans, file);
        Tracer consumer = new WolfTracer(consumerSpans);

        // A message is its property map here.
        Map<String, String> message = new HashMap<>();

        // 1. the order service sends
        Span send = client.start("order send");
        send.attribute("msgId", "msg-1001");
        String fromClient = client.inject(send.context());
        hop("1  client   -> broker  ", fromClient);

        // 2. the broker publishes: the span is created on the "gRPC thread" and ended on a worker
        Span publish = broker.start("message.publish", broker.extract(fromClient));
        publish.attribute("topic", "order-created").attribute("msgId", "msg-1001");
        message.put(TRACE_CONTEXT, broker.inject(publish.context()));
        hop("2  broker   -> disk    ", message.get(TRACE_CONTEXT));

        ExecutorService worker = Executors.newSingleThreadExecutor();
        worker.submit(() -> {
            try (Span append = broker.start("store.append", publish.context())) {
                append.attribute("queueId", 3).attribute("queueOffset", 1024);
            }
            publish.attribute("code", "OK");
            publish.end();
        }).get();
        worker.shutdown();
        worker.awaitTermination(5, TimeUnit.SECONDS);

        send.end();

        // 3. first delivery, the consumer fails
        deliver(broker, consumer, message, 1, true);

        // 4. retry: the retry message copies the properties of the original
        Map<String, String> retryMessage = new HashMap<>(message);
        deliver(broker, consumer, retryMessage, 2, false);

        // 5. tracing off: the same code path, no data and no exception
        broker.disable();
        try (Span span = broker.start("message.publish", broker.extract(message.get(TRACE_CONTEXT)))) {
            span.attribute("topic", "order-created");
        }
        broker.enable();
        file.close();

        System.out.println();
        System.out.println("== spans recorded on each side ==");
        show("client  ", clientSpans);
        show("broker  ", brokerSpans);
        show("consumer", consumerSpans);

        List<SpanData> all = new ArrayList<>();
        all.addAll(clientSpans.getSpans());
        all.addAll(brokerSpans.getSpans());
        all.addAll(consumerSpans.getSpans());
        System.out.println();
        System.out.println("== tree, rebuilt from traceId + parentSpanId ==");
        SpanTree.print(all);
        System.out.println();
        System.out.println("trace file: " + traceFile);
    }

    private static void deliver(
        Tracer broker,
        Tracer consumer,
        Map<String, String> message,
        int attempt,
        boolean fails
    ) {
        // the carrier is always re-read from the message, however long ago it was stored
        try (Span deliver = broker.start("message.deliver", broker.extract(message.get(TRACE_CONTEXT)))) {
            deliver.attribute("consumerGroup", "stock").attribute("deliveryAttempt", attempt);
            hop("   broker   -> consumer", broker.inject(deliver.context()));

            try (Span process = consumer.start("process", consumer.extract(broker.inject(deliver.context())))) {
                process.attribute("msgId", "msg-1001").attribute("deliveryAttempt", attempt);
                if (fails) {
                    process.error(new IllegalStateException("insufficient stock"));
                }
            }
        }
    }

    private static void show(String side, InMemorySpanExporter exporter) {
        for (SpanData span : exporter.getSpans()) {
            System.out.println(
                "  " + side + "  " + span.getName()
                    + " " + span.getContext().getSpanId()
                    + " parent=" + (span.getParentSpanId().isEmpty() ? "-" : span.getParentSpanId())
                    + " " + span.getStatus()
            );
        }
    }

    private static void hop(String step, String carrier) {
        System.out.println(step + "  " + carrier);
    }
}
