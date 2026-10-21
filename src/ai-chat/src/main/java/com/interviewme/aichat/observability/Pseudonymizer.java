package com.interviewme.aichat.observability;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/**
 * Keyed pseudonyms for identifiers exported to Langfuse (LGPD art. 13 §4 / art. 12: data that
 * cannot be re-linked without "additional information kept separately" — here, the key).
 *
 * <p>HMAC-SHA256 rather than a plain hash: a session token or a small numeric visitor id is
 * trivially brute-forceable from an unkeyed digest. The key lives only in the app's env
 * ({@code LANGFUSE_PSEUDONYM_KEY}); Langfuse never sees it. The same key is what lets
 * {@code ForgetMeService} recompute the pseudonym of a session and erase its traces.
 *
 * <p>Output: {@code <kind>-<16 hex>} (64 bits), e.g. {@code cs-3f9a…} for a chat session,
 * {@code v-…} visitor, {@code u-…} app user, {@code t-…} tenant.
 */
public final class Pseudonymizer {

    private static final int HEX_CHARS = 16;

    private final byte[] key;

    public Pseudonymizer(String key) {
        if (key == null || key.length() < 32) {
            throw new IllegalArgumentException(
                "langfuse.pseudonym-key must be set (>= 32 chars) when Langfuse export is enabled");
        }
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    /** Pseudonym of {@code rawId} in namespace {@code kind}; null in → null out. */
    public String of(String kind, Object rawId) {
        if (rawId == null) {
            return null;
        }
        String raw = String.valueOf(rawId);
        if (raw.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal((kind + ":" + raw).getBytes(StandardCharsets.UTF_8));
            return prefix(kind) + "-" + HexFormat.of().formatHex(out).substring(0, HEX_CHARS);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String prefix(String kind) {
        return switch (kind) {
            case "chat_session" -> "cs";
            case "visitor" -> "v";
            case "user" -> "u";
            case "tenant" -> "t";
            default -> kind;
        };
    }
}
