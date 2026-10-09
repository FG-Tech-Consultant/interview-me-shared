package com.interviewme.aichat.springai.prompt;

import org.springframework.ai.template.TemplateRenderer;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spec 053 S-040 (C13) — a {@link TemplateRenderer} that substitutes {@code {name}}
 * placeholders in ONE pass and copies every value verbatim.
 *
 * <p>Why not Spring AI's default {@code StTemplateRenderer}: the profile-chat system prompt
 * must be byte-identical to main's, and its values (retrieved CONTEXT, candidate fields,
 * {@code rag-instructions.json} texts) are arbitrary user-controlled text. StringTemplate's
 * {@code AutoIndentWriter} is not verbatim (verified on 1.1.8 / ST 4.3.4, pinned by
 * {@code RagInstructionsTemplatesTest}):
 * <ul>
 *   <li>it drops every {@code \r} of a value;</li>
 *   <li>it re-indents the continuation lines of a multi-line value with the whitespace in
 *       front of the expression;</li>
 *   <li>it drops the newline that ends a line whose only expression rendered empty.</li>
 * </ul>
 * Values are never re-scanned, so braces, {@code {{x}}}, {@code <x>} or {@code $x} inside
 * a value cannot be interpreted as template syntax. Template text is static (owned by
 * {@link RagInstructionsTemplates}); a placeholder without a value is a programming error
 * and throws, like {@code StTemplateRenderer}'s default {@code ValidationMode.THROW}.
 */
public final class LiteralTemplateRenderer implements TemplateRenderer {

    public static final LiteralTemplateRenderer INSTANCE = new LiteralTemplateRenderer();

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)}");

    private LiteralTemplateRenderer() {
    }

    @Override
    public String apply(String template, Map<String, Object> variables) {
        Objects.requireNonNull(template, "template");
        Map<String, Object> vars = variables == null ? Map.of() : variables;
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder(template.length() + 256);
        int last = 0;
        while (m.find()) {
            String name = m.group(1);
            if (!vars.containsKey(name)) {
                throw new IllegalStateException("Missing template variable '" + name + "'");
            }
            out.append(template, last, m.start());
            out.append(vars.get(name));
            last = m.end();
        }
        out.append(template, last, template.length());
        return out.toString();
    }

    /** Placeholder names of a template, in order of first appearance. */
    public static Set<String> placeholders(String template) {
        Set<String> names = new LinkedHashSet<>();
        Matcher m = PLACEHOLDER.matcher(template);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }
}
