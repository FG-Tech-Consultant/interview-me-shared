package com.interviewme.aichat.lc4j.guardrail;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.guardrail.GuardrailRequestParams;
import dev.langchain4j.guardrail.InputGuardrail;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.guardrail.InputGuardrailExecutor;
import dev.langchain4j.guardrail.InputGuardrailRequest;
import dev.langchain4j.guardrail.InputGuardrailResult;
import dev.langchain4j.guardrail.config.InputGuardrailsConfig;
import dev.langchain4j.invocation.InvocationContext;

import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-041 (C14) — the profile chat's input guardrail chain, run through LangChain4j's own
 * {@link InputGuardrailExecutor} (chain semantics: a rewrite feeds the next guardrail, a
 * {@code fatal} result stops the chain and raises {@link InputGuardrailException}).
 *
 * <p>Why not {@code @InputGuardrails} on the AiServices interface: AiServices runs input
 * guardrails <em>inside</em> the call, after the system message is rendered and after any
 * retrieval augmentor. On this platform the input policies must gate retrieval (a blocked
 * injection costs no RAG call; a redacted e-mail never reaches the retrieval query or the
 * embedding provider — pinned by {@code GuardrailEngineContractTest}), and the system prompt
 * carries the retrieved CONTEXT. So the engine runs this chain first, with the same
 * {@link InputGuardrail} classes and the same {@link GuardrailTurn}, then retrieves, then calls
 * the assistant (whose {@code @OutputGuardrails} run inside the call).
 *
 * <p>Order is main's: anti-injection, scope, PII.
 */
public final class ProfileInputGuardrails {

    /** Guardrail classes, in execution order (also the documentation of the chain). */
    public static final List<Class<? extends InputGuardrail>> CHAIN = List.of(
            AntiInjectionInputGuardrail.class, ScopeInputGuardrail.class, PiiInputGuardrail.class);

    private final InputGuardrailExecutor executor = InputGuardrailExecutor.builder()
            .config(InputGuardrailsConfig.builder().build())
            .guardrails(List.of(new AntiInjectionInputGuardrail(), new ScopeInputGuardrail(), new PiiInputGuardrail()))
            .build();

    /** What the chain decided for one question. */
    public sealed interface Outcome permits Outcome.Allowed, Outcome.Blocked {
        /** The question to retrieve with and send (rewritten or the original). */
        record Allowed(String question) implements Outcome {
        }

        /** The turn is answered by the policy: {@code replyText}, no retrieval, no LLM call. */
        record Blocked(GuardrailTurn.Blocked verdict) implements Outcome {
        }
    }

    /**
     * @param question the visitor's question as stored
     * @param memoryId the chat session (invocation context only)
     * @param turn     toggles, redirect and trace sink of this turn
     */
    public Outcome screen(String question, Object memoryId, GuardrailTurn turn) {
        InvocationContext invocation = InvocationContext.builder()
                .interfaceName(ProfileInputGuardrails.class.getName())
                .methodName("screen")
                .chatMemoryId(memoryId)
                .invocationParameters(turn.asInvocationParameters())
                .timestampNow()
                .build();
        InputGuardrailRequest request = InputGuardrailRequest.builder()
                .userMessage(UserMessage.from(question))
                .commonParams(GuardrailRequestParams.builder()
                        .userMessageTemplate("")
                        .variables(Map.of())
                        .invocationContext(invocation)
                        .build())
                .build();
        try {
            InputGuardrailResult result = executor.execute(request);
            return new Outcome.Allowed(result.hasRewrittenResult() ? result.successfulText() : question);
        } catch (InputGuardrailException e) {
            GuardrailTurn.Blocked verdict = turn.blocked().orElseThrow(() -> e);
            return new Outcome.Blocked(verdict);
        }
    }
}
