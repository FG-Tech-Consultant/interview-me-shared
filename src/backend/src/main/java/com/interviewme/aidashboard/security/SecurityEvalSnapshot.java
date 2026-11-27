package com.interviewme.aidashboard.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

/**
 * Spec 057 Lane C — committed red-team snapshot ({@code classpath:ai-dashboard/security-eval-snapshot.json}),
 * built by {@code specs/057-ai-dashboard/build_security_snapshot.py} from the Spec 052 harness results and
 * the red-team dossier. Counts and category names only.
 *
 * <p>Loaded once; absent (the backend test classpath does not carry sboot resources) or malformed
 * means {@link #get()} returns null and the tab says the snapshot is unavailable.
 */
@Component
@Slf4j
public class SecurityEvalSnapshot {

    public static final String RESOURCE = "ai-dashboard/security-eval-snapshot.json";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private volatile JsonNode cached;
    private volatile boolean loaded;

    public JsonNode get() {
        if (!loaded) {
            synchronized (this) {
                if (!loaded) {
                    cached = load();
                    loaded = true;
                }
            }
        }
        return cached;
    }

    private JsonNode load() {
        ClassPathResource resource = new ClassPathResource(RESOURCE);
        if (!resource.exists()) {
            log.info("security red-team snapshot not on classpath: {}", RESOURCE);
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return parse(in);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("security red-team snapshot unreadable: {}", e.toString());
            return null;
        }
    }

    /** Parses and sanity-checks a snapshot; throws IllegalArgumentException when the shape is wrong. */
    JsonNode parse(InputStream in) throws IOException {
        JsonNode root = objectMapper.readTree(in);
        if (root == null || !root.path("byCategory").isArray() || !root.path("byVariant").isArray()
                || !root.path("totals").isObject()) {
            throw new IllegalArgumentException("snapshot missing byCategory/byVariant/totals");
        }
        return root;
    }
}
