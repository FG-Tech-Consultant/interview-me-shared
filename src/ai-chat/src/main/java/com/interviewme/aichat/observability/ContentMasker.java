package com.interviewme.aichat.observability;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Client-side masking applied to every input/output before it is exported. Langfuse's
 * server-side ingestion masking is an Enterprise feature, and with Langfuse Cloud the point
 * is that the data never leaves — so masking has to happen here, in the JVM.
 *
 * <p>Three capture modes ({@code langfuse.capture-content}):
 * <ul>
 *   <li>{@code NONE} — no content at all; traces carry only metadata, usage, cost, latency.
 *       The only mode that is safe for Langfuse Cloud with real visitor traffic.</li>
 *   <li>{@code MASKED} (default) — regex redaction of structured identifiers below.</li>
 *   <li>{@code FULL} — raw content; DEV / synthetic data only.</li>
 * </ul>
 *
 * <p><b>Limit, stated plainly:</b> regexes catch structured identifiers (e-mail, CPF/CNPJ,
 * phone, card, LinkedIn URL). They do <em>not</em> catch a first name next to an employer
 * typed in free text — which is exactly the pair that identifies a visitor. MASKED reduces
 * exposure; it does not anonymise.
 */
public final class ContentMasker {

    public enum Mode { NONE, MASKED, FULL }

    private record Rule(Pattern pattern, String replacement) {}

    // Order matters: CNPJ/CPF before card/phone so the more specific label wins.
    private static final List<Rule> RULES = List.of(
        new Rule(Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "<email>"),
        new Rule(Pattern.compile("https?://(?:[a-z]{2,3}\\.)?linkedin\\.com/in/[^\\s\"'<>)]+",
            Pattern.CASE_INSENSITIVE), "<linkedin-url>"),
        new Rule(Pattern.compile("\\b\\d{2}\\.?\\d{3}\\.?\\d{3}/?\\d{4}-?\\d{2}\\b"), "<cnpj>"),
        new Rule(Pattern.compile("\\b\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}\\b|\\b\\d{11}\\b"), "<cpf>"),
        new Rule(Pattern.compile("\\b(?:\\d[ -]?){13,19}\\b"), "<card>"),
        new Rule(Pattern.compile("(?:\\+\\d{1,3}[\\s.-]?)?\\(?\\b\\d{2}\\)?[\\s.-]?9?\\d{4}[\\s.-]\\d{4}\\b"), "<phone>")
    );

    private final Mode mode;
    private final int maxChars;

    public ContentMasker(Mode mode, int maxChars) {
        this.mode = mode == null ? Mode.MASKED : mode;
        this.maxChars = Math.max(256, maxChars);
    }

    public Mode mode() {
        return mode;
    }

    /** Returns the exportable form of {@code text}, or null when content capture is off. */
    public String apply(String text) {
        if (text == null || mode == Mode.NONE) {
            return null;
        }
        String out = mode == Mode.FULL ? text : mask(text);
        return out.length() <= maxChars
            ? out
            : out.substring(0, maxChars) + "…[truncated " + (out.length() - maxChars) + " chars]";
    }

    /** Masking only (no capture-mode check, no truncation) — also used for error messages. */
    public static String mask(String text) {
        if (text == null) {
            return null;
        }
        String out = text;
        for (Rule rule : RULES) {
            out = rule.pattern().matcher(out).replaceAll(rule.replacement());
        }
        return out;
    }
}
