package com.interviewme.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Spec 050 — loads the golden dataset.
 *
 * <p>Defaults to the bundled {@code eval/golden-dataset.json}, which carries the
 * profile-independent guardrail cases plus GROUNDED templates. A deployment with real
 * reference answers points {@code ai.eval.dataset-path} at its own file instead —
 * ground truth is tenant data and does not belong in the repo.
 */
@Component
@Slf4j
public class GoldenDataset {

    private static final String BUNDLED = "eval/golden-dataset.json";

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Parsed dataset file. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Dataset(String version, String description, List<GoldenCase> cases) {
        public List<GoldenCase> cases() {
            return cases == null ? List.of() : cases;
        }
    }

    /** Loads the bundled dataset from the classpath. */
    public Dataset loadBundled() {
        try (InputStream is = new ClassPathResource(BUNDLED).getInputStream()) {
            return objectMapper.readValue(is.readAllBytes(), Dataset.class);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read bundled golden dataset " + BUNDLED, e);
        }
    }

    /**
     * Loads a dataset from an absolute filesystem path, falling back to the bundled one
     * when the path is blank.
     */
    public Dataset load(String path) {
        if (path == null || path.isBlank()) {
            return loadBundled();
        }
        try {
            String json = Files.readString(Path.of(path), StandardCharsets.UTF_8);
            Dataset dataset = objectMapper.readValue(json, Dataset.class);
            log.info("Loaded golden dataset from {} cases={}", path, dataset.cases().size());
            return dataset;
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read golden dataset at " + path, e);
        }
    }
}
