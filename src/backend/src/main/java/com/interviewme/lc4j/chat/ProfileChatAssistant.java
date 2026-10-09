package com.interviewme.lc4j.chat;

import com.interviewme.aichat.lc4j.guardrail.GuardrailTurn;
import com.interviewme.aichat.lc4j.guardrail.IdentityOutputGuardrail;
import com.interviewme.aichat.lc4j.guardrail.NoMarkdownOutputGuardrail;
import com.interviewme.aichat.lc4j.guardrail.PiiOutputGuardrail;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.guardrail.OutputGuardrails;

/**
 * Spec 053 L-043 — the profile chat as a LangChain4j AiServices interface.
 *
 * <ul>
 *   <li>the system message is the assembled prompt, passed as the {@code systemPrompt}
 *       <em>value</em> (the toggle logic stays in {@code ProfileChatPromptAssembler});</li>
 *   <li>the user message is the outgoing question (input-guardrail rewrite + sandwich reminder),
 *       also a value, so visitor text containing {@code {{x}}} is never parsed as a template;</li>
 *   <li>history comes from the chat memory (id = session id; read-only store);</li>
 *   <li>output guardrails, in main's order: identity, no-markdown, PII. Each reads the turn's
 *       toggles from the {@link GuardrailTurn} carried in {@code parameters}.</li>
 * </ul>
 * Input guardrails are not declared here: they must run before retrieval (see
 * {@code ProfileInputGuardrails}).
 */
public interface ProfileChatAssistant {

    @SystemMessage("{{systemPrompt}}")
    @UserMessage("{{question}}")
    @OutputGuardrails({IdentityOutputGuardrail.class, NoMarkdownOutputGuardrail.class, PiiOutputGuardrail.class})
    String answer(@MemoryId Object sessionId,
                  @V("systemPrompt") String systemPrompt,
                  @V("question") String question,
                  InvocationParameters parameters);
}
