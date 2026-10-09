package com.interviewme.lc4j.structured;

import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.common.util.TenantContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spec 053 L-063 (C20) — the {@link LinkedInAssistant} bean: an AiServices proxy over the
 * routed platform model ({@code LlmRouterService.chatModel(null, null)}), attributed per call to
 * {@code TenantContext}'s tenant, no user and request kind {@code UNSPECIFIED} — exactly what
 * main's {@code LlmClientAdapter} recorded.
 *
 * <p>The bean depends on {@link LlmRouterService}, so the resilience validator still sees the
 * LinkedIn controllers as LLM-reaching (controller → service → assistant → router).
 */
@Configuration
public class LinkedInAssistantConfig {

    @Bean
    public LinkedInAssistant linkedInAssistant(LlmRouterService llmRouterService) {
        return create(llmRouterService);
    }

    /** The bean's wiring, for tests and fixtures. */
    public static LinkedInAssistant create(LlmRouterService router) {
        return StructuredCalls.assistant(LinkedInAssistant.class,
                StructuredCalls.attributed(router.chatModel(null, null), TenantContext::getTenantId, null,
                        LlmCallContext.DEFAULT_REQUEST_KIND));
    }
}
