package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.IdentityPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;

import java.util.Set;

/** Spec 053 L-041 — {@link IdentityPolicy} as an output guardrail: model meta-commentary is replaced by the in-persona reply. */
public final class IdentityOutputGuardrail extends PolicyOutputGuardrail {

    private static final GuardrailPolicy POLICY = new IdentityPolicy();

    @Override
    protected GuardrailPolicy policy(GuardrailTurn turn) {
        return POLICY;
    }

    @Override
    protected Set<String> toggleKeys() {
        return Set.of("identity");
    }
}
