package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.PiiRedactionPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;

import java.util.Set;

/** Spec 053 L-041 — {@link PiiRedactionPolicy#forOutput()} as an output guardrail: CPF / card numbers are redacted from the answer. */
public final class PiiOutputGuardrail extends PolicyOutputGuardrail {

    private static final GuardrailPolicy POLICY = PiiRedactionPolicy.forOutput();

    @Override
    protected GuardrailPolicy policy(GuardrailTurn turn) {
        return POLICY;
    }

    @Override
    protected Set<String> toggleKeys() {
        return Set.of("personalData");
    }
}
