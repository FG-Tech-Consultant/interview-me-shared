package com.interviewme.byok.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * SSRF guard for BYOK {@code custom-openai}: the server calls the user's
 * {@code customBaseUrl}, so it must be {@code https} on the default port with
 * a host on an explicit allow-list of public OpenAI-compatible providers.
 * Anything else (localhost, IP literals, host.docker.internal, internal proxies,
 * unknown hosts) is rejected. Configure via {@code app.byok.custom-base-url-allowed-hosts}.
 */
@Component
public class ByokBaseUrlPolicy {

    public static final List<String> DEFAULT_ALLOWED_HOSTS = List.of(
        "api.openai.com",
        "api.together.xyz",
        "api.groq.com",
        "openrouter.ai",
        "api.deepseek.com",
        "api.mistral.ai",
        "api.fireworks.ai"
    );

    private final Set<String> allowedHosts;

    @Autowired
    public ByokBaseUrlPolicy(@Value("${app.byok.custom-base-url-allowed-hosts:}") String allowedHostsCsv) {
        this(allowedHostsCsv == null || allowedHostsCsv.isBlank()
            ? DEFAULT_ALLOWED_HOSTS
            : Arrays.asList(allowedHostsCsv.split(",")));
    }

    public ByokBaseUrlPolicy(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts.stream()
            .map(String::trim)
            .filter(h -> !h.isEmpty())
            .map(h -> h.toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet());
    }

    public Set<String> allowedHosts() {
        return allowedHosts;
    }

    /** Returns the normalized URL or throws {@link ByokBaseUrlNotAllowedException}. */
    public String validate(String customBaseUrl) {
        if (customBaseUrl == null || customBaseUrl.isBlank()) {
            throw new ByokBaseUrlNotAllowedException("customBaseUrl is required for provider=custom-openai");
        }
        String trimmed = customBaseUrl.trim();
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new ByokBaseUrlNotAllowedException("customBaseUrl is not a valid URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new ByokBaseUrlNotAllowedException("customBaseUrl must use https");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new ByokBaseUrlNotAllowedException("customBaseUrl must not contain credentials, query or fragment");
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            throw new ByokBaseUrlNotAllowedException("customBaseUrl must use the default https port");
        }
        String host = uri.getHost();
        if (host == null || !allowedHosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw new ByokBaseUrlNotAllowedException(
                "customBaseUrl host is not allowed. Allowed hosts: " + String.join(", ", allowedHosts.stream().sorted().toList()));
        }
        return trimmed;
    }
}
