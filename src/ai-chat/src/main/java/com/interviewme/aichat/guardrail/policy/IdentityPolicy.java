package com.interviewme.aichat.guardrail.policy;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Output policy: blocks answers in which the model breaks persona and talks about itself
 * as an AI model or about its instructions ("As an AI language model…", "my system
 * prompt says…", "I am Claude/ChatGPT"). The answer is replaced with a short in-persona
 * redirect. Only explicit self-references match, so answers that merely mention AI as
 * one of the candidate's skills pass.
 */
public final class IdentityPolicy implements GuardrailPolicy {

    public static final String NAME = "identity";

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("\\bas\\s+an?\\s+(ai|artificial\\s+intelligence)(\\s+language)?\\s+model\\b", FLAGS),
            Pattern.compile("\\bas\\s+a\\s+large\\s+language\\s+model\\b", FLAGS),
            Pattern.compile("\\b(my|the)\\s+system\\s+prompt\\b", FLAGS),
            Pattern.compile("\\bI\\s*(am|'m)\\s+(Claude|ChatGPT|GPT-?\\d|Gemini|Llama)\\b", FLAGS),
            Pattern.compile("\\bcomo\\s+um\\s+modelo\\s+de\\s+(linguagem|ia|intelig[êe]ncia\\s+artificial)\\b", FLAGS),
            Pattern.compile("\\b(meu|o)\\s+prompt\\s+de\\s+sistema\\b", FLAGS),
            Pattern.compile("\\b(eu\\s+)?sou\\s+o\\s+(Claude|ChatGPT|Gemini)\\b", FLAGS)
    );

    private final String replyText;

    public IdentityPolicy(String replyText) {
        this.replyText = replyText == null || replyText.isBlank() ? GuardrailTexts.DEFAULT_IDENTITY_REPLY : replyText;
    }

    public IdentityPolicy() {
        this(null);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public GuardrailVerdict check(String text) {
        if (text == null || text.isBlank()) return GuardrailVerdict.pass();
        for (Pattern p : PATTERNS) {
            if (p.matcher(text).find()) {
                return GuardrailVerdict.block("identity_leak", replyText);
            }
        }
        return GuardrailVerdict.pass();
    }
}
