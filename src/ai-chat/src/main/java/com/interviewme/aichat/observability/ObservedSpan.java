package com.interviewme.aichat.observability;

/**
 * One open observation (trace root, span, generation, retriever, guardrail, evaluator).
 *
 * <p>While open it is the <em>current</em> observation of the calling thread, so anything
 * started underneath it (a router call inside retrieval, a judge call inside an evaluator)
 * nests automatically — the OTel context replaces the {@code LlmUsageContext} thread-local
 * that main threads through by hand. Always use try-with-resources: {@link #close()} ends
 * the observation and restores the previous one.
 *
 * <p>Every setter is a no-op on {@link #NOOP} and must never throw: telemetry cannot fail
 * the request that produced it (same rule as {@code LlmUsageTrackingService}).
 *
 * <p>Content setters ({@link #input}, {@link #output}) go through the exporter's masking
 * policy; identifier setters ({@link #session}, {@link #subject}) through pseudonymisation.
 */
public interface ObservedSpan extends AutoCloseable {

    /** Prompt / question / query. Masked (or dropped) per {@code langfuse.capture-content}. */
    ObservedSpan input(Object value);

    /** Answer / retrieved docs / scores. Same masking policy as {@link #input}. */
    ObservedSpan output(Object value);

    /** Filterable metadata ({@code langfuse.observation.metadata.<key>}). Never put content here. */
    ObservedSpan metadata(String key, Object value);

    /** Trace-level metadata ({@code langfuse.trace.metadata.<key>}); only meaningful on a trace root. */
    ObservedSpan traceMetadata(String key, Object value);

    /** Generation-only: token usage as the app measured it (see proxy caveat in the comparison doc). */
    ObservedSpan usage(int inputTokens, int outputTokens, int totalTokens);

    /** Trace-level: Langfuse session = one chat session. Raw key in, pseudonym out. */
    ObservedSpan session(String rawSessionKey);

    /** Trace-level: Langfuse user ({@code visitor}, {@code user}). Raw id in, pseudonym out. */
    ObservedSpan subject(String kind, Object rawId);

    /** Trace-level: tenant as a pseudonymous metadata key (never the numeric id). */
    ObservedSpan tenant(Long tenantId);

    ObservedSpan level(ObservationLevel level, String statusMessage);

    /** Marks the observation ERROR with a masked, class-qualified message. */
    ObservedSpan error(Throwable error);

    /** Pointer to this observation's trace for async continuation and scores. */
    TraceRef traceRef();

    /** Ends the observation and restores the previously current one. Idempotent. */
    @Override
    void close();

    ObservedSpan NOOP = new ObservedSpan() {
        @Override public ObservedSpan input(Object value) { return this; }
        @Override public ObservedSpan output(Object value) { return this; }
        @Override public ObservedSpan metadata(String key, Object value) { return this; }
        @Override public ObservedSpan traceMetadata(String key, Object value) { return this; }
        @Override public ObservedSpan usage(int in, int out, int total) { return this; }
        @Override public ObservedSpan session(String rawSessionKey) { return this; }
        @Override public ObservedSpan subject(String kind, Object rawId) { return this; }
        @Override public ObservedSpan tenant(Long tenantId) { return this; }
        @Override public ObservedSpan level(ObservationLevel level, String statusMessage) { return this; }
        @Override public ObservedSpan error(Throwable error) { return this; }
        @Override public TraceRef traceRef() { return TraceRef.NONE; }
        @Override public void close() { }
    };
}
