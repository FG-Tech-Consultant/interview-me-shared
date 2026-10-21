package com.interviewme.aichat.observability;

import java.util.Map;

/**
 * Port between the app and whatever records LLM traces. On {@code impl/langfuse} this is
 * the piece that replaces main's hand-written audit/telemetry writers ({@code rag_audit},
 * the Spec 049 cost snapshot and conversation coordinates on {@code llm_usage_event}).
 *
 * <p>Two implementations: {@link NoopLlmObservability} (default, {@code langfuse.enabled=false})
 * and {@code LangfuseObservability} (OpenTelemetry → Langfuse OTLP endpoint). Call sites do
 * not branch on which one is active.
 */
public interface LlmObservability {

    boolean isEnabled();

    /** Opens a new trace (root observation) and makes it current. */
    ObservedSpan startTrace(String name, TraceInfo info);

    /**
     * The observation currently open on this thread, as a non-owning view ({@code close()}
     * does nothing). Lets deep call sites stamp trace attributes once the data exists —
     * e.g. the chat session is only known after the turn trace was opened.
     */
    ObservedSpan current();

    /** Child of the current observation, or a new root when none is open. */
    ObservedSpan startObservation(String name, ObservationType type);

    /** One provider attempt. Becomes its own trace when no trace is open (non-chat calls). */
    ObservedSpan startGeneration(String name, GenerationInfo info);

    /** Zero-duration event under the current observation (failover, gate timeout). */
    void event(String name, ObservationLevel level, String message, Map<String, ?> metadata);

    /** Continues {@code ref}'s trace from another thread (e.g. the async RAGAS worker). */
    ObservedSpan resume(TraceRef ref, String name, ObservationType type);

    /** Attaches a numeric score (RAGAS faithfulness, relevancy…) to a trace/observation. */
    void score(TraceRef ref, String name, double value, String comment);
}
