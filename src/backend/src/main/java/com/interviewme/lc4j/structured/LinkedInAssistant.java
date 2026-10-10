package com.interviewme.lc4j.structured;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-063 (C20) — replaces the common {@code LlmClient} prompt-only port used by the
 * LinkedIn profile analysis and the inbox draft.
 *
 * <p>Parity quirks kept from main's {@code LlmClientAdapter}: the fixed system prompt
 * {@value #SYSTEM_PROMPT}, the whole prompt as a single user message, request kind
 * {@code UNSPECIFIED} and the tenant read from {@code TenantContext} when the call runs (see
 * {@link LinkedInAssistantConfig}). Framework retries are off; the services keep their manual
 * 3-try loop.
 */
public interface LinkedInAssistant {

    String SYSTEM_PROMPT = "You are a helpful AI assistant.";

    /**
     * Raw reply for the profile scoring and additional-suggestion prompts. These keep main's
     * strict parser in {@code LinkedInPromptService}: a reply wrapped in prose must fall back,
     * which LangChain4j's lenient JSON extraction would not do.
     */
    @SystemMessage(SYSTEM_PROMPT)
    @UserMessage("{{prompt}}")
    String complete(@V("prompt") String prompt);

    /**
     * Inbox draft. Raw reply too, parsed by main's rules in {@code LinkedInDraftService} (JSON →
     * category + reply, anything else → OTHER + raw text): a record return type would append
     * AiServices' JSON-format instructions to the prompt, which main never sent.
     */
    @SystemMessage(SYSTEM_PROMPT)
    @UserMessage("{{prompt}}")
    String draft(@V("prompt") String prompt);
}
