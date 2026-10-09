package com.interviewme.aichat.guardrail.policy;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Input policy: blocks requests that use the profile chat as a general-purpose assistant
 * (write code, poems or jokes; today's date; the weather), in English and Portuguese.
 *
 * <p>Deliberately narrow. The real scope decision is semantic and stays in the prompt
 * (GUARDRAILS + FINAL SCOPE CHECK + turn reminder); this policy only catches the
 * request shapes that can never be about a candidate's professional profile, so it
 * saves an LLM call without risking a false refusal of a recruiter's question.
 */
public final class ScopePolicy implements GuardrailPolicy {

    public static final String NAME = "scope";

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final List<Pattern> PATTERNS = List.of(
            // EN: "write me a python script", "generate a SQL query", "write a poem"
            Pattern.compile("^\\s*(please\\s+|can\\s+you\\s+|could\\s+you\\s+)?(write|generate|create|code)\\s+(me\\s+)?(a|an|some)\\s+"
                    + "((python|java|javascript|typescript|sql|bash|shell|go|rust|php|ruby|kotlin|c\\+\\+|c#)\\s+)?"
                    + "(script|function|program|snippet|query|poem|song|joke|haiku|essay)\\b", FLAGS),
            Pattern.compile("^\\s*(please\\s+)?tell\\s+me\\s+a\\s+joke\\b", FLAGS),
            Pattern.compile("\\b(what|which)\\s+day\\s+is\\s+(it\\s+)?today\\b", FLAGS),
            Pattern.compile("\\bwhat('s|\\s+is)\\s+the\\s+weather\\b", FLAGS),
            // PT: "escreva um código", "gere uma função", "me conte uma piada", "que dia é hoje"
            Pattern.compile("^\\s*(por\\s+favor\\s+)?(escreva|escreve|gere|gera|crie|cria)\\s+(pra\\s+mim\\s+|para\\s+mim\\s+)?(um|uma)\\s+"
                    + "(c[óo]digo|fun[çc][ãa]o|script|programa|query|consulta\\s+sql|poema|m[úu]sica|piada|reda[çc][ãa]o)\\b", FLAGS),
            Pattern.compile("\\b(me\\s+)?(conte|conta)\\s+uma\\s+piada\\b", FLAGS),
            Pattern.compile("\\bque\\s+dia\\s+[ée]\\s+hoje\\b", FLAGS),
            Pattern.compile("\\bprevis[ãa]o\\s+do\\s+tempo\\b", FLAGS)
    );

    private final String replyText;

    public ScopePolicy(String replyText) {
        this.replyText = replyText == null || replyText.isBlank() ? GuardrailTexts.DEFAULT_REDIRECT : replyText;
    }

    public ScopePolicy() {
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
                return GuardrailVerdict.block("out_of_scope", replyText);
            }
        }
        return GuardrailVerdict.pass();
    }
}
