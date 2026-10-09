package com.interviewme.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.service.chat.ProfilePromptFacts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Spec 053 REQ-006 — shared inputs of the backend contract tests: the real
 * {@code rag-instructions.json} (it lives in {@code sboot} resources, outside this
 * module's classpath, so it is read from the source tree) and the synthetic candidate.
 *
 * <p>Byte-identical on every branch.
 */
public final class ContractInstructions {

    /** Synthetic candidate of tenant 1 (no real person). */
    public static final ProfilePromptFacts ALPHA = new ProfilePromptFacts(
            "Candidate Alpha", "Backend Engineer at acme-widgets", "Builds Kafka streaming pipelines.",
            "Remote", List.of("English", "Portuguese"));

    private static final ObjectMapper JSON = new ObjectMapper();

    private ContractInstructions() {
    }

    /** Raw text of {@code sboot/src/main/resources/rag-instructions.json}. */
    public static String raw() {
        Path path = Path.of("..", "sboot", "src", "main", "resources", "rag-instructions.json");
        if (!Files.exists(path)) {
            path = Path.of("src", "sboot", "src", "main", "resources", "rag-instructions.json");
        }
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException("rag-instructions.json not found from " + Path.of("").toAbsolutePath(), e);
        }
    }

    /** One text value of the instructions, by JSON pointer (e.g. {@code /guardrails/off_topic_response}). */
    public static String at(String pointer) {
        try {
            JsonNode root = JSON.readTree(raw());
            return root.at(pointer).asText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
