package com.interviewme.aidashboard.quality;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

/**
 * Spec 057 Lane B — the committed, aggregated Spec 052 harness snapshot
 * ({@code classpath:ai-dashboard/quality-eval-snapshot.json}, built by
 * {@code specs/057-ai-dashboard/build_quality_snapshot.py}). Counts and category keys only.
 *
 * <p>Loaded once and cached; absent (e.g. the backend test classpath, which does not carry
 * sboot resources) means {@link #get()} returns null and the tab says so.
 */
@Component
@Slf4j
public class QualityEvalSnapshot {

    public static final String RESOURCE = "ai-dashboard/quality-eval-snapshot.json";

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
            log.info("quality harness snapshot not on classpath: {}", RESOURCE);
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return parse(in);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("quality harness snapshot unreadable: {}", e.toString());
            return null;
        }
    }

    /** Parses and sanity-checks a snapshot; throws IllegalArgumentException when the shape is wrong. */
    JsonNode parse(InputStream in) throws IOException {
        JsonNode root = objectMapper.readTree(in);
        if (root == null || !root.path("runs").isArray() || !root.path("categories").isArray()
                || !root.path("testSetCases").canConvertToInt()) {
            throw new IllegalArgumentException("snapshot missing runs/categories/testSetCases");
        }
        return root;
    }
}
