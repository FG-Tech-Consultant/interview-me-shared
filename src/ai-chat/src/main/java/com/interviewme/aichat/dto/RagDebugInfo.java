package com.interviewme.aichat.dto;

/**
 * Spec 042 — retrieval telemetry echoed to the test-mode chat UI so RAG
 * strategies can be compared live. Content-free by design: only the strategy
 * name, elapsed retrieval time and retrieved-context length.
 */
public record RagDebugInfo(String strategy, long retrievalMs, int contextChars) {}
