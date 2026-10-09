package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.ScopePolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;

import java.util.Set;

/** Spec 053 L-041 — {@link ScopePolicy} as an input guardrail: clearly off-scope requests are blocked with the off-topic redirect. */
public final class ScopeInputGuardrail extends PolicyInputGuardrail {

    @Override
    protected GuardrailPolicy policy(GuardrailTurn turn) {
        return new ScopePolicy(turn.redirect());
    }

    @Override
    protected Set<String> toggleKeys() {
        return Set.of("scope", "offTopic");
    }
}
