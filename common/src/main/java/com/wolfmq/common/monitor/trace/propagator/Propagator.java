package com.wolfmq.common.monitor.trace.propagator;

import com.wolfmq.common.monitor.trace.TraceContext;
import java.util.Collection;

/**
 * Moves a trace context across a boundary as a string.
 *
 * <p>The propagator owns the keys it declares via {@link #fields()}: inject writes
 * only those keys, extract reads only the carrier strings it is given, and
 * allow-lists or cleanup code consult {@code fields()} instead of hardcoding key
 * names. The format itself (W3C traceparent today) is a wire decision, not a
 * swappable detail: changing it would break interop with instrumented clients.
 *
 * <p>Never throws. An unparseable candidate is skipped; nothing to return means
 * {@link TraceContext#INVALID}.
 */
public interface Propagator {

    /** Carrier keys this format owns, for example {@code ["traceparent"]}. */
    Collection<String> fields();

    /** Encodes a context. An empty string, never null, when there is nothing to propagate. */
    String inject(TraceContext context);

    /**
     * Decodes the candidates in order; the first one that parses wins. Null, blank
     * and malformed candidates are skipped. If none parses, returns
     * {@link TraceContext#INVALID}.
     */
    TraceContext extract(String... carriers);
}
