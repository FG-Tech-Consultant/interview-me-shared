package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailVerdict;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.guardrail.InputGuardrail;
import dev.langchain4j.guardrail.InputGuardrailRequest;
import dev.langchain4j.guardrail.InputGuardrailResult;

import java.util.Set;

/**
 * Spec 053 L-041 (C14) — a LangChain4j {@link InputGuardrail} over one shared
 * {@code aichat.guardrail.policy} rule:
 * {@code Pass} → {@code success()}, {@code Block} → {@code fatal(reason)} (the reply text is
 * recorded on the {@link GuardrailTurn}), {@code Rewrite} → {@code successWith(newText)}, i.e. a
 * rewritten {@code UserMessage} for the outgoing request only.
 */
public abstract class PolicyInputGuardrail implements InputGuardrail {

    /** The policy for this turn (some take the configured redirect). */
    protected abstract GuardrailPolicy policy(GuardrailTurn turn);

    /** Spec 045 toggle keys that switch this policy off. */
    protected abstract Set<String> toggleKeys();

    @Override
    public InputGuardrailResult validate(InputGuardrailRequest request) {
        return validate(PolicyGuardrailSupport.text(request.userMessage()), GuardrailTurn.from(request));
    }

    /** Standalone use (no AiServices invocation): every policy on, default replies. */
    @Override
    public InputGuardrailResult validate(UserMessage userMessage) {
        return validate(PolicyGuardrailSupport.text(userMessage), GuardrailTurn.defaults());
    }

    private InputGuardrailResult validate(String text, GuardrailTurn turn) {
        if (turn.isDisabled(toggleKeys())) {
            return success();
        }
        GuardrailVerdict verdict = PolicyGuardrailSupport.check(policy(turn), text, turn, "input");
        return switch (verdict) {
            case GuardrailVerdict.Block block -> fatal(block.reason());
            case GuardrailVerdict.Rewrite rewrite -> successWith(rewrite.newText());
            case GuardrailVerdict.Pass pass -> success();
        };
    }
}
