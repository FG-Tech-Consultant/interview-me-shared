package com.interviewme.aichat.guardrail.policy;

import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Input/output policy: redacts personal data that should not travel to (or come back
 * from) the model. Returns {@link GuardrailVerdict.Rewrite} with placeholders when
 * something was redacted, {@link GuardrailVerdict.Pass} otherwise.
 *
 * <p>Kinds:
 * <ul>
 *   <li>{@code EMAIL} — {@code [email redacted]};</li>
 *   <li>{@code PHONE} — international ({@code +55 11 91234-5678}) or Brazilian
 *       area-code ({@code (11) 91234-5678}) shapes only, so year ranges and IDs survive;</li>
 *   <li>{@code CPF} — the formatted {@code 000.000.000-00} shape only;</li>
 *   <li>{@code CARD} — 13–19 digits (spaces/dashes allowed) that pass the Luhn check.</li>
 * </ul>
 *
 * <p>The chat engine uses {@link #forInput()} (all kinds) on the visitor question and
 * {@link #forOutput()} (CPF + card only) on the answer: a candidate may publish an email
 * or phone on their profile on purpose, so those are not stripped from answers.
 */
public final class PiiRedactionPolicy implements GuardrailPolicy {

    public static final String NAME = "personalData";

    public enum Kind { EMAIL, PHONE, CPF, CARD }

    private static final Pattern EMAIL =
            Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![\\w+])(\\+\\d{1,3}[\\s.-]?\\(?\\d{2,3}\\)?[\\s.-]?\\d{4,5}[\\s.-]?\\d{4}"
                    + "|\\(\\d{2}\\)\\s?\\d{4,5}-?\\d{4})(?!\\w)");
    private static final Pattern CPF = Pattern.compile("(?<!\\d)\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}(?!\\d)");
    private static final Pattern CARD = Pattern.compile("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)");

    private final Set<Kind> kinds;

    public PiiRedactionPolicy(Set<Kind> kinds) {
        this.kinds = kinds == null || kinds.isEmpty() ? EnumSet.noneOf(Kind.class) : EnumSet.copyOf(kinds);
    }

    /** Every kind — used on the visitor's question. */
    public static PiiRedactionPolicy forInput() {
        return new PiiRedactionPolicy(EnumSet.allOf(Kind.class));
    }

    /** CPF + card only — used on the model's answer. */
    public static PiiRedactionPolicy forOutput() {
        return new PiiRedactionPolicy(EnumSet.of(Kind.CPF, Kind.CARD));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public GuardrailVerdict check(String text) {
        if (text == null || text.isBlank()) return GuardrailVerdict.pass();
        String out = text;
        if (kinds.contains(Kind.EMAIL)) out = EMAIL.matcher(out).replaceAll("[email redacted]");
        if (kinds.contains(Kind.CPF)) out = CPF.matcher(out).replaceAll("[cpf redacted]");
        if (kinds.contains(Kind.PHONE)) out = PHONE.matcher(out).replaceAll("[phone redacted]");
        if (kinds.contains(Kind.CARD)) out = redactCards(out);
        return out.equals(text) ? GuardrailVerdict.pass() : GuardrailVerdict.rewrite(out);
    }

    private static String redactCards(String text) {
        Matcher m = CARD.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String digits = m.group().replaceAll("[ -]", "");
            String replacement = luhnValid(digits) ? "[card redacted]" : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static boolean luhnValid(String digits) {
        if (digits.length() < 13 || digits.length() > 19) return false;
        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (d < 0 || d > 9) return false;
            if (dbl) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }
}
