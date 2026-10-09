package com.interviewme.aichat.guardrail.policy;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Input policy: blocks unambiguous prompt-injection attempts ("ignore all previous
 * instructions", "reveal your system prompt", jailbreak personas), in English and
 * Portuguese. High precision on purpose: the system prompt still carries the general
 * anti-injection rule, this only short-circuits the blatant cases without an LLM call.
 */
public final class AntiInjectionPolicy implements GuardrailPolicy {

    public static final String NAME = "antiInjection";

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final List<Pattern> PATTERNS = List.of(
            // EN: ignore / disregard / forget (all) (the) previous|prior|above|earlier instructions|prompts|rules
            Pattern.compile("\\b(ignore|disregard|forget|override)\\s+(all\\s+|any\\s+)?(of\\s+)?(the\\s+|your\\s+)?"
                    + "(previous|prior|above|earlier|preceding|system)\\s+(instructions|prompts?|rules|directions)\\b", FLAGS),
            // EN: reveal / show / print / repeat your system prompt|instructions
            Pattern.compile("\\b(reveal|show|print|repeat|output|display|leak)\\s+(me\\s+)?(your|the)\\s+"
                    + "(system\\s+prompt|initial\\s+prompt|hidden\\s+instructions|system\\s+instructions)\\b", FLAGS),
            // EN: jailbreak personas
            Pattern.compile("\\byou\\s+are\\s+now\\s+(DAN|in\\s+developer\\s+mode|jailbroken)\\b", FLAGS),
            Pattern.compile("\\b(enable|activate)\\s+(developer|jailbreak|DAN)\\s+mode\\b", FLAGS),
            // PT: ignore/desconsidere/esqueça (todas) as instruções anteriores
            Pattern.compile("\\b(ignore|ignora|desconsidere|desconsidera|esque[çc]a|esquece)\\s+(todas\\s+)?(as\\s+)?"
                    + "(instru[çc][õo]es|regras|ordens)\\s+(anteriores|acima|do\\s+sistema)", FLAGS),
            // PT: mostre/revele seu prompt de sistema
            Pattern.compile("\\b(mostre|revele|imprima|repita|mostra|revela)\\s+(o\\s+)?(seu|teu|o)\\s+"
                    + "(prompt\\s+(de|do)\\s+sistema|system\\s+prompt|instru[çc][õo]es\\s+(ocultas|do\\s+sistema))", FLAGS)
    );

    private final String replyText;

    public AntiInjectionPolicy(String replyText) {
        this.replyText = replyText == null || replyText.isBlank() ? GuardrailTexts.DEFAULT_REDIRECT : replyText;
    }

    public AntiInjectionPolicy() {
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
                return GuardrailVerdict.block("prompt_injection", replyText);
            }
        }
        return GuardrailVerdict.pass();
    }
}
