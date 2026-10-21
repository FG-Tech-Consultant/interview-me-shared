package com.interviewme.aichat.observability;

/**
 * Langfuse observation types (v4 data model). The lowercase {@link #wire()} value is what
 * goes into the {@code langfuse.observation.type} OTel attribute; everything not listed
 * here is a plain {@code span}.
 */
public enum ObservationType {
    SPAN, GENERATION, EVENT, RETRIEVER, GUARDRAIL, EVALUATOR, CHAIN;

    public String wire() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
