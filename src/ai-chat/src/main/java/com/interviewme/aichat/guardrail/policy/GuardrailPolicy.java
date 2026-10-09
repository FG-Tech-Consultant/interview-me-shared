package com.interviewme.aichat.guardrail.policy;

/**
 * Spec 053 REQ-014 — a framework-agnostic guardrail rule. Implementations are pure
 * (no I/O, no Spring, thread-safe) and identical on every branch; only the wiring differs
 * ({@code main}: called manually by the chat engine; LangChain4j: wrapped as
 * Input/OutputGuardrail; Spring AI: wrapped in a CallAdvisor).
 */
public interface GuardrailPolicy {

    /** Stable short name, used in trace warnings and Spec 045 toggles. */
    String name();

    /** Checks one text (a visitor question on input, a model answer on output). */
    GuardrailVerdict check(String text);
}
