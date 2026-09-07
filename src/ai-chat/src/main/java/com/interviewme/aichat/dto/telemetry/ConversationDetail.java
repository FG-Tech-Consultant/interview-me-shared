package com.interviewme.aichat.dto.telemetry;

import java.util.List;

/** Spec 049 — drill-down payload: one conversation's rollup plus every LLM call in it. */
public record ConversationDetail(
    ConversationRow summary,
    List<TurnEvent> events
) {
}
