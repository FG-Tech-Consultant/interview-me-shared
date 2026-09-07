package com.interviewme.aichat.dto;

/**
 * Spec 044 — a single RAG pipeline stage completion, streamed live to the
 * test-mode console the moment the stage finishes. Content-free (timings +
 * provider only), matching the 042/043 privacy posture.
 *
 * @param key      stage key: multiQuery|hyde|lexical|vector|dedup|rerank|graph|compression|llmAnswer
 * @param label    human-friendly label (also mirrored as a frontend i18n key)
 * @param ms       elapsed milliseconds for this stage
 * @param ordinal  0-based execution order within the turn
 * @param provider LLM provider name for LLM-backed stages (rerank, llmAnswer); null otherwise
 */
public record StageEvent(
    String key,
    String label,
    long ms,
    int ordinal,
    String provider
) {}
