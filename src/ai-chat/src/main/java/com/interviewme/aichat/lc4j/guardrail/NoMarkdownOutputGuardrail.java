package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.NoMarkdownPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;

import java.util.Set;

/** Spec 053 L-041 — {@link NoMarkdownPolicy} as an output guardrail: markdown is stripped from the answer. */
public final class NoMarkdownOutputGuardrail extends PolicyOutputGuardrail {

    private static final GuardrailPolicy POLICY = new NoMarkdownPolicy();

    @Override
    protected GuardrailPolicy policy(GuardrailTurn turn) {
        return POLICY;
    }

    @Override
    protected Set<String> toggleKeys() {
        return Set.of("noMarkdown");
    }
}
