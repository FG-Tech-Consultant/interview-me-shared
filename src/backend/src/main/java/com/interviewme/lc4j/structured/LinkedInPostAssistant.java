package com.interviewme.lc4j.structured;

import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-060 (C18) — recruiter-side LinkedIn post draft (free text). The system prompt is
 * the tenant-resolved {@code LINKEDIN_POST_DRAFT} slot, passed as a variable because the slot
 * default contains literal {@code {{companyName}}}-style placeholders that main sends verbatim.
 * {@link Result} carries the token usage the response reports back to the recruiter.
 */
public interface LinkedInPostAssistant {

    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    Result<String> draft(@V("system") String systemPrompt, @V("prompt") String userPrompt);
}
