package com.interviewme.audit;

import java.util.Locale;
import java.util.Set;

/**
 * Wave 28 / spec 020 (Phase 1) — query-string sanitizer.
 *
 * <p>Replaces values of token / secret / password parameter keys with
 * {@code ***REDACTED***} <em>before</em> the audit row is persisted.
 * Mandatory per spec AC-12 — a leak in {@code oauth2_audit_log} is a
 * post-incident audit risk on top of the original request log leak.
 *
 * <p>Match is case-insensitive on the parameter name. Hard-coded list
 * (no config) so the leak can't be widened by a misconfigured env. Add
 * to the list on PR review when introducing any new OAuth2 / auth
 * parameter.
 *
 * <p>Idempotent: redacting an already-redacted string is a no-op.
 * Null/empty input passes through unchanged.
 */
public final class QueryStringRedactor {

    private static final Set<String> REDACT_KEYS = Set.of(
        "access_token",
        "refresh_token",
        "id_token",
        "code",
        "client_secret",
        "client_assertion",
        "password",
        "secret",
        "token",
        "api_key",
        "apikey",
        // 2026-05-06 PM feedback #5 (gap A) — CPF is LGPD-sensitive PII.
        // Should never appear in a query string in practice (we POST it),
        // but redact defensively in case a misconfigured client sends it.
        "cpf"
    );

    private static final String REDACTED = "***REDACTED***";

    private QueryStringRedactor() {
        // utility — no instances
    }

    /**
     * Walk {@code queryString}, replace any redact-key value with
     * {@link #REDACTED}, return the rebuilt string. Leaves keys, the
     * {@code &} separators, and bare flags ({@code ?foo} with no
     * {@code =}) unchanged.
     */
    public static String redact(String queryString) {
        if (queryString == null || queryString.isEmpty()) {
            return queryString;
        }
        String[] pairs = queryString.split("&");
        StringBuilder out = new StringBuilder(queryString.length());
        for (int i = 0; i < pairs.length; i++) {
            if (i > 0) {
                out.append('&');
            }
            String pair = pairs[i];
            int eq = pair.indexOf('=');
            if (eq < 0) {
                // bare key, nothing to redact
                out.append(pair);
                continue;
            }
            String key = pair.substring(0, eq);
            String normalizedKey = key.toLowerCase(Locale.ROOT);
            if (REDACT_KEYS.contains(normalizedKey)) {
                out.append(key).append('=').append(REDACTED);
            } else {
                out.append(pair);
            }
        }
        return out.toString();
    }
}
