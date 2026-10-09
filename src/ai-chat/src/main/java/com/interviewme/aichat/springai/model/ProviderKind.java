package com.interviewme.aichat.springai.model;

/** Spec 053 S-004 — the wire protocol behind a registered provider. */
public enum ProviderKind {
    /** OpenAI chat-completions protocol: api.openai.com, the claude-proxy bridge, any extra provider. */
    OPENAI_COMPATIBLE,
    ANTHROPIC,
    GEMINI,
    OLLAMA
}
