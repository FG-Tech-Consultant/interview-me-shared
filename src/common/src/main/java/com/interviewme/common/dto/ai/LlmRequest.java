package com.interviewme.common.dto.ai;

/**
 * Simple LLM request DTO for services that build prompt strings.
 *
 * <p>Spec 053 S-063 — no production code uses this on {@code impl/spring-ai} any more (the
 * LinkedIn callers use {@code LinkedInChatCalls}, and the sboot {@code LlmClientAdapter} is
 * gone). It stays only because {@code integration/AbstractIntegrationTest} still declares an
 * {@code LlmClient} bean; S-WP-INTEG deletes this package together with that bean.
 */
@Deprecated(forRemoval = true)
public record LlmRequest(
    String prompt,
    String actionType
) {}
