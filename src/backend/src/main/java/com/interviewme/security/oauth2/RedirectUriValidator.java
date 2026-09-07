package com.interviewme.security.oauth2;

import com.interviewme.exception.OAuth2InvalidRequestException;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;

/**
 * RFC 6749 §3.1.2.4 + OAuth 2.0 Security BCP §4.1.1: redirect_uri must
 * EXACTLY match a registered URI, with one narrow exception: the port
 * segment may be wildcarded for 127.0.0.1 URLs (local CLI flows). Wildcard
 * subdomains are FORBIDDEN.
 *
 * <p>The Wave 21 oauth2_registered_client.redirect_uris column is a TEXT
 * field; Wave 25 reinterprets it as a JSON array of patterns. To stay
 * dependency-free we accept either a JSON array or comma-separated list
 * (defensive parsing — both shapes get registered by ApiClientsPage).
 */
@Component
public class RedirectUriValidator {

    public void validate(String presented, String registeredAllowlist) {
        if (presented == null || presented.isBlank()) {
            throw new OAuth2InvalidRequestException("redirect_uri is required");
        }
        if (registeredAllowlist == null || registeredAllowlist.isBlank()) {
            throw new OAuth2InvalidRequestException(
                "Client has no registered redirect_uri allowlist");
        }
        for (String pattern : parsePatterns(registeredAllowlist)) {
            if (matches(pattern, presented)) {
                return;
            }
        }
        throw new OAuth2InvalidRequestException(
            "redirect_uri does not match any registered allowlist entry");
    }

    private List<String> parsePatterns(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            // Naive JSON-array parse: "[\"http://...\",\"https://...\"]"
            // Avoids pulling jackson into a security-critical path.
            String inner = trimmed.substring(1, trimmed.length() - 1);
            return Arrays.stream(inner.split(","))
                .map(String::trim)
                .map(s -> s.replaceAll("^\"|\"$", ""))
                .filter(s -> !s.isBlank())
                .toList();
        }
        return Arrays.stream(trimmed.split("[,\\s]+"))
            .filter(s -> !s.isBlank())
            .toList();
    }

    boolean matches(String pattern, String presented) {
        if (pattern.equals(presented)) {
            return true;
        }
        // Only allow port wildcard on 127.0.0.1
        try {
            URI patternUri = new URI(pattern.replace(":*", ":0"));
            URI presentedUri = new URI(presented);
            if (!"127.0.0.1".equals(patternUri.getHost())
                || !"127.0.0.1".equals(presentedUri.getHost())) {
                return false;
            }
            if (!safeEqual(patternUri.getScheme(), presentedUri.getScheme())) {
                return false;
            }
            if (!safeEqual(patternUri.getPath(), presentedUri.getPath())) {
                return false;
            }
            // Pattern uses :* port → any presented port is accepted.
            if (pattern.contains(":*")) {
                return presentedUri.getPort() > 0;
            }
            return patternUri.getPort() == presentedUri.getPort();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private boolean safeEqual(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
