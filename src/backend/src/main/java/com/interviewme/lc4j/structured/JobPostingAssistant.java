package com.interviewme.lc4j.structured;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-060 (C18) — AI job description.
 *
 * <p>Returns the raw reply on purpose: the output contract is the tagged-section format
 * ({@code [DESCRIPTION]…[/DESCRIPTION]}, {@code [SUGGESTED_SKILLS:…]}) defined by the
 * tenant-overridable {@code JOB_DESCRIPTION} prompt slot, not JSON, so a record return type
 * (which makes LangChain4j append JSON format instructions) would contradict tenants' prompts.
 * {@code JobPostingAiService} keeps main's tag parser.
 *
 * <p>The system prompt is a variable, not a template: the platform default contains a literal
 * {@code {{locale}}} that main sends verbatim, and LangChain4j would fail rendering it.
 */
public interface JobPostingAssistant {

    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    String write(@V("system") String systemPrompt, @V("prompt") String userPrompt);
}
