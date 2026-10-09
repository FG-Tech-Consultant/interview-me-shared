package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.PiiRedactionPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;

import java.util.Set;

/** Spec 053 L-041 — {@link PiiRedactionPolicy#forInput()} as an input guardrail: visitor PII is redacted in the outgoing request only. */
public final class PiiInputGuardrail extends PolicyInputGuardrail {

    private static final GuardrailPolicy POLICY = PiiRedactionPolicy.forInput();

    @Override
    protected GuardrailPolicy policy(GuardrailTurn turn) {
        return POLICY;
    }

    @Override
    protected Set<String> toggleKeys() {
        return Set.of("personalData");
    }
}
