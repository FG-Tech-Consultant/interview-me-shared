package com.interviewme.aichat.lc4j.guardrail;

import com.interviewme.aichat.guardrail.policy.GuardrailPolicy;
import com.interviewme.aichat.guardrail.policy.GuardrailVerdict;
import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import lombok.extern.slf4j.Slf4j;

/** Shared verdict handling of the input/output wrappers (trace labels, block bookkeeping). */
@Slf4j
final class PolicyGuardrailSupport {

    private PolicyGuardrailSupport() {
    }

    /** Runs {@code policy} and records trace labels / the block verdict on {@code turn}. */
    static GuardrailVerdict check(GuardrailPolicy policy, String text, GuardrailTurn turn, String direction) {
        GuardrailVerdict verdict = policy.check(text);
        if (verdict instanceof GuardrailVerdict.Block block) {
            turn.warn("guardrail:" + policy.name() + ":block");
            turn.block(new GuardrailTurn.Blocked(policy.name(), block.reason(), block.replyText()));
            log.info("profile_chat {} guardrail blocked policy={} reason={}", direction, policy.name(), block.reason());
        } else if (verdict instanceof GuardrailVerdict.Rewrite) {
            turn.warn("guardrail:" + policy.name() + ":rewrite");
        }
        return verdict;
    }

    static String text(UserMessage message) {
        if (message == null) return null;
        if (message.hasSingleText()) return message.singleText();
        StringBuilder sb = new StringBuilder();
        for (Content c : message.contents()) {
            if (c instanceof TextContent t) sb.append(t.text());
        }
        return sb.toString();
    }
}
