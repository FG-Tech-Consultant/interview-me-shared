package com.interviewme.service;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Wave 33 / Spec 030 — Server-side sanitization for HiringManager-curated
 * content.
 *
 * <p>Defense in depth: the public HM page also DOMPurify-sanitizes the
 * rendered markdown client-side, but rejecting raw HTML / XSS payloads
 * at the validation boundary keeps malicious payloads out of the DB
 * entirely (so legacy frontends or third-party renderers cannot leak
 * them later).
 */
@Component
public class HiringManagerSanitizer {

    /**
     * Forbidden tags inside the bio markdown. We reject the whole input
     * if any of these tags appear (with or without attributes). The
     * matcher is case-insensitive — {@code <ScRiPt>} is rejected too.
     */
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile(
        "<\\s*(script|iframe|style|object|embed|svg|math|link|meta|frame|frameset|applet|form|input|button|textarea|select|video|audio|source|track|base)\\b",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * {@code on*=} event-handler attributes (onload, onclick, onerror, …).
     * Matches both quoted and unquoted attribute values.
     */
    private static final Pattern EVENT_HANDLER_PATTERN = Pattern.compile(
        "\\son[a-z]+\\s*=",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * {@code javascript:} / {@code data:} / {@code vbscript:} URL schemes
     * inside markdown links {@code [text](url)} and images {@code ![](url)}.
     * Whitespace before/after the scheme is also caught.
     */
    private static final Pattern DANGEROUS_URL_SCHEME_PATTERN = Pattern.compile(
        "\\(\\s*(javascript|data|vbscript|file)\\s*:",
        Pattern.CASE_INSENSITIVE
    );

    /** HTTPS-only URL allow-list for photoUrl + each links.* value. */
    private static final Pattern HTTPS_URL_PATTERN = Pattern.compile(
        "^https://.+",
        Pattern.CASE_INSENSITIVE
    );

    private static final Set<String> ALLOWED_LINK_KEYS =
        Set.of("linkedin", "github", "twitter", "mastodon", "website", "x", "bluesky");

    /**
     * @throws BioContainsHtmlException if the bio contains forbidden tags
     *         or attributes. Returns the bio unchanged on success.
     */
    public String sanitizeBio(String bio) {
        if (bio == null || bio.isBlank()) return bio;

        if (HTML_TAG_PATTERN.matcher(bio).find()) {
            throw new BioContainsHtmlException(
                "HTML tags are not allowed in the bio. Use Markdown formatting instead.");
        }
        if (EVENT_HANDLER_PATTERN.matcher(bio).find()) {
            throw new BioContainsHtmlException(
                "Event-handler attributes are not allowed in the bio.");
        }
        if (DANGEROUS_URL_SCHEME_PATTERN.matcher(bio).find()) {
            throw new BioContainsHtmlException(
                "javascript:, data:, vbscript: and file: URL schemes are not allowed in bio links.");
        }
        return bio;
    }

    /** True iff the URL starts with {@code https://} (case-insensitive). */
    public boolean isHttpsUrl(String url) {
        return url != null && HTTPS_URL_PATTERN.matcher(url).matches();
    }

    /**
     * @throws InvalidUrlException when the URL is non-blank and doesn't
     *         match the https:// allow-list. {@code null} / blank is OK
     *         (optional field).
     */
    public void validateHttpsOrThrow(String url, String fieldName) {
        if (url == null || url.isBlank()) return;
        if (!isHttpsUrl(url)) {
            throw new InvalidUrlException(fieldName + " must start with https://");
        }
    }

    /**
     * Validates the {@code links} jsonb map: known key allow-list +
     * https-only values + at most 500 chars. Returns the same map (or null).
     */
    public Map<String, String> validateLinks(Map<String, String> links) {
        if (links == null || links.isEmpty()) return links;
        for (Map.Entry<String, String> e : links.entrySet()) {
            String key = e.getKey() == null ? "" : e.getKey().toLowerCase(Locale.ROOT);
            if (!ALLOWED_LINK_KEYS.contains(key)) {
                throw new InvalidUrlException(
                    "Unsupported link key '" + e.getKey() + "'. Allowed: " + ALLOWED_LINK_KEYS);
            }
            String value = e.getValue();
            if (value == null || value.isBlank()) continue;
            if (value.length() > 500) {
                throw new InvalidUrlException(
                    "Link " + key + " URL must be at most 500 characters");
            }
            if (!isHttpsUrl(value)) {
                throw new InvalidUrlException(
                    "Link " + key + " must start with https://");
            }
        }
        return links;
    }

    /**
     * Slug auto-generation from a free-text name. Lowercase, alphanumeric,
     * single hyphens between segments, at most 80 chars (leaves headroom
     * for collision-avoidance suffixes from the service layer).
     */
    public String slugify(String name) {
        if (name == null || name.isBlank()) return "";
        String slug = name.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s-]", "")
            .replaceAll("\\s+", "-")
            .replaceAll("-+", "-")
            .replaceAll("^-|-$", "");
        if (slug.length() > 80) slug = slug.substring(0, 80);
        return slug;
    }

    /** Bio rejected by the HTML/XSS allow-list — controller maps to 400. */
    public static class BioContainsHtmlException extends IllegalArgumentException {
        public BioContainsHtmlException(String message) { super(message); }
    }

    /** URL rejected by the https-only allow-list — controller maps to 400. */
    public static class InvalidUrlException extends IllegalArgumentException {
        public InvalidUrlException(String message) { super(message); }
    }
}
