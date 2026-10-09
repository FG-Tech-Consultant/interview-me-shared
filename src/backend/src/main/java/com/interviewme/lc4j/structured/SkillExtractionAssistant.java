package com.interviewme.lc4j.structured;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-060 (C18) — skill extraction.
 *
 * <p>Returns the raw reply: main's prompt asks for a top-level JSON <em>array</em>, and
 * LangChain4j 1.22 cannot ask for one without JSON-schema mode — a {@code List<Record>} return
 * type has no text format instructions ({@code PojoCollectionOutputParser.formatInstructions()}
 * throws {@code IllegalStateException}), and its line-by-line fallback parser silently keeps
 * only the last object of a prose-wrapped array. {@code SkillExtractionService} keeps main's
 * array parser.
 */
public interface SkillExtractionAssistant {

    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    String extract(@V("system") String systemPrompt, @V("prompt") String text);
}
