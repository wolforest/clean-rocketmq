package com.wolfmq.common.monitor.trace.demo;

import com.wolfmq.common.monitor.trace.export.SpanData;
import com.wolfmq.common.monitor.trace.utils.Status;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rebuilds the span trees from exported records, using nothing but the ids:
 * group by trace id, then hang every span under the span whose id is its parent id.
 */
final class SpanTree {

    private SpanTree() {
    }

    static void print(List<SpanData> spans) {
        Map<String, List<SpanData>> traces = new LinkedHashMap<>();
        for (SpanData span : spans) {
            traces.computeIfAbsent(span.getContext().getTraceId(), key -> new ArrayList<>()).add(span);
        }

        for (Map.Entry<String, List<SpanData>> trace : traces.entrySet()) {
            List<SpanData> ofTrace = new ArrayList<>(trace.getValue());
            ofTrace.sort(Comparator.comparingLong(SpanData::getStartEpochMillis));

            Set<String> known = new HashSet<>();
            Map<String, List<SpanData>> children = new HashMap<>();
            List<SpanData> roots = new ArrayList<>();
            for (SpanData span : ofTrace) {
                known.add(span.getContext().getSpanId());
            }
            for (SpanData span : ofTrace) {
                String parent = span.getParentSpanId();
                if (parent.isEmpty() || !known.contains(parent)) {
                    roots.add(span);
                } else {
                    children.computeIfAbsent(parent, key -> new ArrayList<>()).add(span);
                }
            }

            System.out.println("trace " + trace.getKey() + "  (" + ofTrace.size() + " spans)");
            for (SpanData root : roots) {
                printNode(root, children, 1);
            }
        }
    }

    private static void printNode(SpanData span, Map<String, List<SpanData>> children, int depth) {
        StringBuilder line = new StringBuilder();
        line.append("   ".repeat(depth)).append("└─ ")
            .append(span.getName()).append(' ')
            .append(millis(span.getDurationNanos())).append(' ')
            .append(span.getStatus());
        if (span.getStatus() == Status.ERROR) {
            line.append(" (")
                .append(span.getAttributes().getOrDefault("exception.message",
                    span.getAttributes().getOrDefault("error.message", "")))
                .append(')');
        }
        System.out.println(line);

        for (SpanData child : children.getOrDefault(span.getContext().getSpanId(), List.of())) {
            printNode(child, children, depth + 1);
        }
    }

    private static String millis(long nanos) {
        long micros = nanos / 1_000L;
        return micros / 1_000L + "." + String.format("%03d", micros % 1_000L) + "ms";
    }
}
