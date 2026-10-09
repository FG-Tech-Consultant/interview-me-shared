package com.interviewme.aichat.lc4j.structured;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-061 (C18) — the RAGAS judge's grading call as a LangChain4j AiServices method.
 *
 * <p>Returns the raw reply: each RAGAS metric asks for a different JSON shape (claims, verdicts,
 * questions, a top-level array), so there is no single record to map onto, and the judge's
 * contract is "first balanced JSON value, or null = not measured" — LangChain4j's lenient
 * extraction takes the <em>last</em> JSON block instead. {@code JudgeClient} keeps main's parser.
 * Prompts are variables, not templates, so braces in the graded text are sent verbatim.
 */
public interface JudgeAssistant {

    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    String grade(@V("system") String systemPrompt, @V("prompt") String userPrompt);
}
