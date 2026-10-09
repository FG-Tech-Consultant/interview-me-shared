package com.interviewme.aichat.springai.guardrail;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.chat.client.advisor.SafeGuardAdvisor;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 S-041 (C14) — SHOWCASE ONLY, OFF BY DEFAULT: Spring AI's built-in
 * {@link SafeGuardAdvisor} fed from {@code /guardrails/blocked_topics} of
 * {@code rag-instructions.json}, with {@code /guardrails/off_topic_response} as the failure
 * reply.
 *
 * <p>It is not wired anywhere (no bean, no property). Main has no equivalent keyword policy:
 * {@code blocked_topics} is prompt text the model interprets, and the closest code policy,
 * {@code ScopePolicy}, matches request SHAPES ("write me a script", "what's the weather"),
 * not topic keywords. {@code SafeGuardAdvisor} blocks on a plain substring match of any
 * sensitive word anywhere in the prompt, which on the real topic list would refuse
 * legitimate recruiter questions, so turning it on would be a behaviour change, not a port.
 * It exists to show the framework's stock option in COMPARISON.md.
 */
public final class SafeGuardAdvisorConfig {

    /** Same position as the custom guardrail advisor: outside usage tracking, so a refusal writes no usage row. */
    public static final int ORDER = GuardrailCallAdvisor.ORDER;

    private SafeGuardAdvisorConfig() {
    }

    /** Builds the stock advisor from parsed instructions; null when there is no topic list. */
    public static SafeGuardAdvisor fromInstructions(JsonNode instructions) {
        if (instructions == null) {
            return null;
        }
        JsonNode topics = instructions.at("/guardrails/blocked_topics");
        if (!topics.isArray() || topics.isEmpty()) {
            return null;
        }
        List<String> words = new ArrayList<>();
        topics.forEach(t -> words.add(t.asText()));
        SafeGuardAdvisor.Builder builder = SafeGuardAdvisor.builder().sensitiveWords(words).order(ORDER);
        String reply = instructions.at("/guardrails/off_topic_response").asText();
        if (reply != null && !reply.isBlank()) {
            builder.failureResponse(reply);
        }
        return builder.build();
    }
}
