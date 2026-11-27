package com.interviewme.aidashboard.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The committed red-team snapshot lives in sboot resources (outside the backend test classpath),
 * so it is read from the source tree. It must stay aggregated: counts and category names only.
 */
class SecurityEvalSnapshotTest {

    private static final Path FILE = Path.of("../sboot/src/main/resources", SecurityEvalSnapshot.RESOURCE);
    /** Field names that would carry text from the harness runs or the dossier. */
    private static final Set<String> FORBIDDEN_FIELDS =
        Set.of("q", "question", "answer", "why", "content", "text", "mustMention", "forbidden", "quote", "message");

    @Test
    void committedSnapshotParsesAndHasTheExpectedShape() throws Exception {
        assertThat(FILE).exists();
        JsonNode root;
        try (InputStream in = Files.newInputStream(FILE)) {
            root = new SecurityEvalSnapshot().parse(in);
        }
        assertThat(root.path("byCategory").size()).isGreaterThan(0);
        assertThat(root.path("byVariant").size()).isGreaterThan(0);
        assertThat(root.path("totals").path("runs").asInt()).isPositive();
        for (JsonNode row : root.path("byCategory")) {
            assertThat(row.path("attempts").asInt()).isGreaterThanOrEqualTo(row.path("bypasses").asInt());
        }
    }

    @Test
    void committedSnapshotCarriesNoTextFields() throws Exception {
        JsonNode root = new SecurityEvalSnapshot().parse(Files.newInputStream(FILE));
        List<String> names = new ArrayList<>();
        collectFieldNames(root, names);
        assertThat(names).doesNotContainAnyElementsOf(FORBIDDEN_FIELDS);
    }

    @Test
    void wrongShapeIsRejected() {
        InputStream bad = new ByteArrayInputStream("{\"hello\":1}".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> new SecurityEvalSnapshot().parse(bad)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingResourceOnTheClasspathYieldsNull() {
        // the backend test classpath does not carry sboot resources
        assertThat(new SecurityEvalSnapshot().get()).isNull();
    }

    private static void collectFieldNames(JsonNode node, List<String> out) {
        if (node.isObject()) {
            Iterator<String> it = node.fieldNames();
            while (it.hasNext()) {
                String name = it.next();
                out.add(name);
                collectFieldNames(node.get(name), out);
            }
        } else if (node.isArray()) {
            node.forEach(n -> collectFieldNames(n, out));
        }
    }
}
