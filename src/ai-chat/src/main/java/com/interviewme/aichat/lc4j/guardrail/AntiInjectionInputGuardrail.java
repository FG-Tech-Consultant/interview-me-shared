package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.AntiInjectionPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;

import java.util.Set;

/** Spec 053 L-041 — {@link AntiInjectionPolicy} as an input guardrail: blatant prompt injection is blocked with the off-topic redirect. */
public final class AntiInjectionInputGuardrail extends PolicyInputGuardrail {

    @Override
    protected GuardrailPolicy policy(GuardrailTurn turn) {
        return new AntiInjectionPolicy(turn.redirect());
    }

    @Override
    protected Set<String> toggleKeys() {
        return Set.of("antiInjection");
    }
}
