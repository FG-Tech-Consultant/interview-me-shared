package com.interviewme.lc4j.structured;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-060 (C18) — salary suggestion as a LangChain4j AiServices call.
 *
 * <p>It returns the raw reply text, parsed by main's {@code SalarySuggestionService.parseLlmJson}
 * (fence strip, first flat JSON object). A record return type would make AiServices append its
 * "You must answer strictly in the following JSON format" instructions to the user message, which
 * changes the prompt sent to the model; the owner review (1.1.0) requires the exact request of
 * {@code c40dbcf}, so the structured mapping stays main's.
 *
 * <p>Prompts are passed as template <em>variables</em> ({@code {{system}}}, {@code {{prompt}}}),
 * never as templates: a variable value is inserted verbatim.
 */
public interface SalaryAssistant {

    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    String suggest(@V("system") String systemPrompt, @V("prompt") String userPrompt);
}
