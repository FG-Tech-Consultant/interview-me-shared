package com.interviewme.aichat.guardrail.policy;

/**
 * Spec 053 REQ-014 — the outcome of one guardrail policy check.
 *
 * <ul>
 *   <li>{@link Pass} — the text is fine as is;</li>
 *   <li>{@link Block} — do not send / do not show the text; reply with {@code replyText}
 *       instead. {@code reason} is a short machine label (no user content);</li>
 *   <li>{@link Rewrite} — use {@code newText} instead. On input this changes only the
 *       outgoing LLM request (never the stored message).</li>
 * </ul>
 */
public sealed interface GuardrailVerdict
        permits GuardrailVerdict.Pass, GuardrailVerdict.Block, GuardrailVerdict.Rewrite {

    /** Singleton pass verdict. */
    Pass PASS = new Pass();

    static Pass pass() {
        return PASS;
    }

    static Block block(String reason, String replyText) {
        return new Block(reason, replyText);
    }

    static Rewrite rewrite(String newText) {
        return new Rewrite(newText);
    }

    record Pass() implements GuardrailVerdict {
    }

    record Block(String reason, String replyText) implements GuardrailVerdict {
    }

    record Rewrite(String newText) implements GuardrailVerdict {
    }
}
