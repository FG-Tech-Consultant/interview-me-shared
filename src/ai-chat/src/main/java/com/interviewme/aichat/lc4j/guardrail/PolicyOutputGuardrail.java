package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailVerdict;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailRequest;
import dev.langchain4j.guardrail.OutputGuardrailResult;

import java.util.Set;

/**
 * Spec 053 L-041 (C14) — a LangChain4j {@link OutputGuardrail} over one shared
 * {@code aichat.guardrail.policy} rule:
 * {@code Pass} → {@code success()}, {@code Block} → {@code fatal(reason)} (the in-persona reply
 * is recorded on the {@link GuardrailTurn}; the remaining output guardrails do not run, as on
 * main), {@code Rewrite} → {@code successWith(newText)} (the next guardrail sees the rewrite).
 * An answer without text passes untouched.
 */
public abstract class PolicyOutputGuardrail implements OutputGuardrail {

    protected abstract GuardrailPolicy policy(GuardrailTurn turn);

    protected abstract Set<String> toggleKeys();

    @Override
    public OutputGuardrailResult validate(OutputGuardrailRequest request) {
        AiMessage answer = request.responseFromLLM() == null ? null : request.responseFromLLM().aiMessage();
        return validate(answer, GuardrailTurn.from(request));
    }

    /** Standalone use (no AiServices invocation): every policy on, default replies. */
    @Override
    public OutputGuardrailResult validate(AiMessage responseFromLLM) {
        return validate(responseFromLLM, GuardrailTurn.defaults());
    }

    private OutputGuardrailResult validate(AiMessage answer, GuardrailTurn turn) {
        if (turn.isDisabled(toggleKeys())) {
            return success();
        }
        String text = answer == null ? null : answer.text();
        if (text == null) {
            return success();
        }
        GuardrailVerdict verdict = PolicyGuardrailSupport.check(policy(turn), text, turn, "output");
        return switch (verdict) {
            case GuardrailVerdict.Block block -> fatal(block.reason());
            case GuardrailVerdict.Rewrite rewrite -> successWith(rewrite.newText());
            case GuardrailVerdict.Pass pass -> success();
        };
    }
}
