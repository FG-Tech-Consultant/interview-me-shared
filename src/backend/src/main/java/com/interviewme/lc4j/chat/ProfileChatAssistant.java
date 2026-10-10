package com.interviewme.lc4j.chat;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/**
 * Spec 053 L-043 — the profile chat as a LangChain4j AiServices interface.
 *
 * <ul>
 *   <li>the system message is the assembled prompt, passed as the {@code systemPrompt}
 *       <em>value</em> (the toggle logic stays in {@code ProfileChatPromptAssembler});</li>
 *   <li>the user message is the outgoing last user turn (with the sandwich reminder), also a
 *       value, so visitor text containing {@code {{x}}} is never parsed as a template;</li>
 *   <li>the earlier turns come from the chat memory (id = session id; per-turn, read-only).</li>
 * </ul>
 *
 * <p>Guardrails are prompt text only, exactly as on {@code main}: the {@code rag-instructions.json}
 * blocks inside the system prompt plus the user-turn reminder, and the model applies them. No
 * {@code @InputGuardrails} / {@code @OutputGuardrails} are declared (Spec 053 owner review 1.1.0:
 * no pre-emptive blocking, classifier, redaction or output rewriting in the request path).
 */
public interface ProfileChatAssistant {

    @SystemMessage("{{systemPrompt}}")
    @UserMessage("{{question}}")
    String answer(@MemoryId Object sessionId,
                  @V("systemPrompt") String systemPrompt,
                  @V("question") String question);
}
