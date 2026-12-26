/**
 * Carrier-side of tracing: the port and every implementation of it.
 *
 * <p>A propagator moves a {@link com.wolfmq.common.monitor.trace.TraceContext}
 * across a boundary as a string. It owns the keys it declares via
 * {@link com.wolfmq.common.monitor.trace.propagator.Propagator#fields()}: inject
 * writes only those keys, extract reads only the carrier strings it is given, and
 * allow-lists or cleanup code consult {@code fields()} instead of hardcoding key
 * names. The format (W3C traceparent today) is a wire decision, not a swappable
 * detail: changing it would break interop with instrumented clients.
 */
package com.wolfmq.common.monitor.trace.propagator;
