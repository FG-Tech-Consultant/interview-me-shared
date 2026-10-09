package com.interviewme.common.dto.ai;

/**
 * Simple LLM client interface for services that use prompt-based requests.
 *
 * <p>Spec 053 S-063 — no production code uses this on {@code impl/spring-ai} any more (the
 * LinkedIn callers use {@code LinkedInChatCalls}, and the sboot {@code LlmClientAdapter} is
 * gone). It stays only because {@code integration/AbstractIntegrationTest} still declares an
 * {@code LlmClient} bean; S-WP-INTEG deletes this package together with that bean.
 */
@Deprecated(forRemoval = true)
public interface LlmClient {
    LlmResponse complete(LlmRequest request);
}
