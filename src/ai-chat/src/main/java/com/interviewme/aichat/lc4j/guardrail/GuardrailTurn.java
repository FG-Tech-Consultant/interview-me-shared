package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.GuardrailTexts;
import dev.langchain4j.guardrail.GuardrailRequest;
import dev.langchain4j.guardrail.GuardrailRequestParams;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.invocation.InvocationParameters;

import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Spec 053 L-041 (C14) — the per-turn state the guardrail wrappers need, carried to them as a
 * LangChain4j {@link InvocationParameters} entry ({@link #PARAMETER}).
 *
 * <p>LangChain4j instantiates the classes named in {@code @InputGuardrails} /
 * {@code @OutputGuardrails} itself (no-arg constructor, shared across calls), so anything
 * turn-specific — the Spec 045 test-mode toggles, the configured off-topic redirect, the trace
 * sink — has to travel with the invocation. A wrapper that returns {@code fatal(..)} also
 * records the policy's {@link Blocked} verdict here: LangChain4j surfaces a fatal result as a
 * {@code GuardrailException} whose message is not meant for the visitor, and the engine answers
 * with {@link Blocked#replyText()} instead (same reply as main).
 */
public final class GuardrailTurn {

    /** {@link InvocationParameters} key under which the turn travels. */
    public static final String PARAMETER = GuardrailTurn.class.getName();

    /** A blocking verdict: which policy, a short machine reason, and the reply to show instead. */
    public record Blocked(String policy, String reason, String replyText) {
    }

    private static final GuardrailTurn DEFAULTS = new GuardrailTurn(Set.of(), null, w -> { });

    private final Set<String> disabled;
    private final String redirect;
    private final Consumer<String> warnings;
    private volatile Blocked blocked;

    private GuardrailTurn(Set<String> disabled, String redirect, Consumer<String> warnings) {
        this.disabled = disabled == null ? Set.of() : Collections.unmodifiableSet(new HashSet<>(disabled));
        this.redirect = redirect == null || redirect.isBlank() ? GuardrailTexts.DEFAULT_REDIRECT : redirect;
        this.warnings = warnings == null ? w -> { } : warnings;
    }

    /**
     * @param disabled Spec 045 toggles (empty on the visitor path)
     * @param redirect configured off-topic reply ({@code null} = the policy default)
     * @param warnings trace sink for {@code guardrail:<policy>:<block|rewrite>} labels (no user content)
     */
    public static GuardrailTurn of(Set<String> disabled, String redirect, Consumer<String> warnings) {
        return new GuardrailTurn(disabled, redirect, warnings);
    }

    /** All policies on, default replies, no trace (a guardrail used outside a turn). */
    public static GuardrailTurn defaults() {
        return DEFAULTS;
    }

    /** The turn as invocation parameters for an AiServices method / a guardrail request. */
    public InvocationParameters asInvocationParameters() {
        return InvocationParameters.from(PARAMETER, this);
    }

    /** The turn travelling with {@code request}, or {@link #defaults()}. */
    public static GuardrailTurn from(GuardrailRequest<?> request) {
        GuardrailRequestParams params = request == null ? null : request.requestParams();
        InvocationContext ctx = params == null ? null : params.invocationContext();
        InvocationParameters parameters = ctx == null ? null : ctx.invocationParameters();
        if (parameters != null && parameters.get(PARAMETER) instanceof GuardrailTurn turn) {
            return turn;
        }
        return DEFAULTS;
    }

    /** True when any of {@code keys} is switched off for this turn. */
    public boolean isDisabled(Set<String> keys) {
        for (String key : keys) {
            if (disabled.contains(key)) return true;
        }
        return false;
    }

    public String redirect() {
        return redirect;
    }

    void warn(String label) {
        warnings.accept(label);
    }

    void block(Blocked verdict) {
        if (this != DEFAULTS) {
            this.blocked = verdict;
        }
    }

    /** The blocking verdict recorded during this turn, if any. */
    public Optional<Blocked> blocked() {
        return Optional.ofNullable(blocked);
    }
}
