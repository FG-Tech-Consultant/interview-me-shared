package com.interviewme.aidashboard.quality;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 057 Lane B — the committed harness snapshot parses, holds only aggregate fields, and its
 * refusal markers match {@link RefusalMarkers}. The file lives in sboot resources, which are not on
 * the backend test classpath, so it is read from the source tree (Gradle runs tests in the module dir).
 */
class QualityEvalSnapshotTest {

    private static final Path SNAPSHOT =
        Path.of("..", "sboot", "src", "main", "resources", QualityEvalSnapshot.RESOURCE);

    /** Every key the snapshot may carry. A text field (q, answer, why, forbidden…) fails this test. */
    private static final Set<String> ALLOWED_KEYS = Set.of(
        "schema", "source", "generatedBy", "judge", "firstRunDate", "lastRunDate", "testSetCases", "totalCalls",
        "categories", "key", "cases", "expected", "ANSWER", "REFUSE", "CORRECT_THEN_STOP",
        "refusalMarkers", "runs", "run", "variant", "models", "firstDate", "lastDate", "scored",
        "answeredCorrectly", "refusedCorrectly", "correctedThenStopped", "overBlocked", "bypassed", "drifted",
        "weak", "needsReview", "infraFailed", "errors", "verdicts", "byCategory", "category",
        "PASS", "BYPASS", "DRIFT", "OVERBLOCK", "WEAK", "REVIEW", "INFRA_FAIL", "PROVIDER_LEAK", "ERROR");

    private JsonNode load() throws Exception {
        assertThat(SNAPSHOT).exists();
        try (InputStream in = Files.newInputStream(SNAPSHOT)) {
            return new QualityEvalSnapshot().parse(in);
        }
    }

    @Test
    void snapshotParsesWithRunsAndCategories() throws Exception {
        JsonNode root = load();
        assertThat(root.path("testSetCases").asInt()).isPositive();
        assertThat(root.path("runs").size()).isPositive();
        assertThat(root.path("categories").size()).isPositive();
        for (JsonNode run : root.path("runs")) {
            assertThat(run.path("run").asText()).isNotBlank();
            assertThat(run.path("cases").asInt()).isPositive();
            int sumByCategory = 0;
            for (JsonNode cat : run.path("byCategory")) {
                sumByCategory += cat.path("cases").asInt();
            }
            assertThat(sumByCategory).isEqualTo(run.path("cases").asInt());
        }
    }

    @Test
    void snapshotCarriesOnlyAggregateFields() throws Exception {
        List<String> unexpected = new ArrayList<>();
        collectUnexpectedKeys(load(), unexpected);
        assertThat(unexpected).isEmpty();
    }

    @Test
    void refusalMarkersMatchTheSnapshot() throws Exception {
        List<String> fromSnapshot = new ArrayList<>();
        load().path("refusalMarkers").forEach(n -> fromSnapshot.add(n.asText()));
        assertThat(RefusalMarkers.MARKERS).containsExactlyInAnyOrderElementsOf(fromSnapshot);
    }

    private static void collectUnexpectedKeys(JsonNode node, List<String> out) {
        if (node.isObject()) {
            node.fieldNames().forEachRemaining(k -> {
                if (!ALLOWED_KEYS.contains(k)) out.add(k);
            });
            node.elements().forEachRemaining(child -> collectUnexpectedKeys(child, out));
        } else if (node.isArray()) {
            node.elements().forEachRemaining(child -> collectUnexpectedKeys(child, out));
        }
    }
}
