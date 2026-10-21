package com.interviewme.aichat.observability;

import java.util.Map;

/** Default when Langfuse is disabled: every call is free and returns {@link ObservedSpan#NOOP}. */
public final class NoopLlmObservability implements LlmObservability {

    public static final NoopLlmObservability INSTANCE = new NoopLlmObservability();

    @Override public boolean isEnabled() { return false; }
    @Override public ObservedSpan startTrace(String name, TraceInfo info) { return ObservedSpan.NOOP; }
    @Override public ObservedSpan current() { return ObservedSpan.NOOP; }
    @Override public ObservedSpan startObservation(String name, ObservationType type) { return ObservedSpan.NOOP; }
    @Override public ObservedSpan startGeneration(String name, GenerationInfo info) { return ObservedSpan.NOOP; }
    @Override public void event(String name, ObservationLevel level, String message, Map<String, ?> metadata) { }
    @Override public ObservedSpan resume(TraceRef ref, String name, ObservationType type) { return ObservedSpan.NOOP; }
    @Override public void score(TraceRef ref, String name, double value, String comment) { }
}
