package com.interviewme.aichat.guardrail.policy;

import java.util.regex.Pattern;

/**
 * Output policy: the chat widget renders plain text, and the prompt already asks for no
 * markdown. When the model uses it anyway, this strips the syntax and keeps the words:
 * ATX headers ({@code ## Title} → {@code Title}), bold/strong markers
 * ({@code **x**}, {@code __x__} → {@code x}) and leading bullet markers
 * ({@code - item} / {@code * item} → {@code item}). Numbered lists and single
 * {@code *} / {@code _} are left alone (too ambiguous to strip safely).
 */
public final class NoMarkdownPolicy implements GuardrailPolicy {

    public static final String NAME = "noMarkdown";

    private static final Pattern HEADER = Pattern.compile("(?m)^[ \\t]{0,3}#{1,6}[ \\t]+");
    private static final Pattern BOLD_STAR = Pattern.compile("\\*\\*(\\S(?:.*?\\S)?)\\*\\*");
    private static final Pattern BOLD_UNDERSCORE = Pattern.compile("__(\\S(?:.*?\\S)?)__");
    private static final Pattern BULLET = Pattern.compile("(?m)^([ \\t]*)[-*][ \\t]+(?=\\S)");

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public GuardrailVerdict check(String text) {
        if (text == null || text.isBlank()) return GuardrailVerdict.pass();
        String out = HEADER.matcher(text).replaceAll("");
        out = BOLD_STAR.matcher(out).replaceAll("$1");
        out = BOLD_UNDERSCORE.matcher(out).replaceAll("$1");
        out = BULLET.matcher(out).replaceAll("$1");
        return out.equals(text) ? GuardrailVerdict.pass() : GuardrailVerdict.rewrite(out);
    }
}
