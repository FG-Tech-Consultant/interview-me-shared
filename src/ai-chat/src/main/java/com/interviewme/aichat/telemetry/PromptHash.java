package com.interviewme.aichat.telemetry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Spec 050 — stable short identity for the prompt <em>template</em> behind an LLM call.
 *
 * <p>Every RAGAS score stored by spec 043 was uncorrelatable with the prompt that
 * produced it: {@code AiPromptDefaults} carries no version marker, and
 * {@code AiPromptOverride} records only {@code updated_at}/{@code updated_by} — not the
 * text. So a quality regression could be seen but never attributed.
 *
 * <p>A content hash is used rather than a hand-maintained version string because a
 * manual bump depends on discipline nobody sustains (see {@code SalaryPrompts.PROMPT_VERSION},
 * which exists but only ever reached a cache key). A hash is automatic, and it covers
 * per-tenant overrides for free.
 *
 * <h2>What to hash</h2>
 * Hash the <b>template</b>, never the rendered prompt. A rendered chat prompt embeds the
 * candidate profile and the retrieved context, so it changes on every request and every
 * row would get a unique hash — carrying the cost of the column with none of the value.
 * Hash the stable instruction surface instead: the {@code rag-instructions.json} content,
 * or the resolved {@code AiPromptSlot} text.
 *
 * <p>12 hex chars (48 bits) is far past collision risk for the handful of prompt
 * revisions a deployment ever sees, and stays readable in a log line or a dashboard
 * facet.
 */
public final class PromptHash {

    /** Column width for {@code prompt_hash} across rag_audit and llm_usage_event. */
    public static final int LENGTH = 12;

    private PromptHash() {
        throw new AssertionError("no instances");
    }

    /**
     * Returns the first {@link #LENGTH} hex chars of the SHA-256 of {@code template},
     * or {@code null} when there is nothing to hash — a null hash reads as "unknown
     * prompt revision", which is honest, whereas a hash of the empty string would
     * silently group unrelated rows together.
     */
    public static String of(String template) {
        if (template == null || template.isBlank()) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] out = digest.digest(template.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(out).substring(0, LENGTH);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandated by the JLS platform spec; unreachable.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
