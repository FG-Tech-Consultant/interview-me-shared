package com.interviewme.lc4j.structured;

import dev.langchain4j.model.output.structured.Description;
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

    /** Inbox draft (category + reply) as a record. */
    @SystemMessage(SYSTEM_PROMPT)
    @UserMessage("{{prompt}}")
    DraftReply draft(@V("prompt") String prompt);

    record DraftReply(
            @Description("one of RECRUITER, AGENCY, FOUNDER, SPAM, OTHER") String category,
            @Description("the reply draft, 2-4 sentences") String suggestedReply) {
    }
}
