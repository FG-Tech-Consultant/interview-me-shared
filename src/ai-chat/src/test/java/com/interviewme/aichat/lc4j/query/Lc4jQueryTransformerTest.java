package com.interviewme.aichat.lc4j.query;

import com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.RecordingChatModel;
import com.interviewme.aichat.lc4j.rag.RagQueries;
import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import dev.langchain4j.rag.query.Query;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 L-028 — multi-query expansion as a {@code QueryTransformer} (main's system + user
 * request, original kept first, main's parsing) and the custom HyDE transformer (passage emitted as a hyde-flagged
 * query). The pipeline-level HyDE embedding prefix is covered in {@code Lc4jRagPipelineTest}.
 */
class Lc4jQueryTransformerTest {

    private static final Query ORIGINAL = RagQueries.query("Does Candidate Alpha know Kafka?", 1L);

    @Test
    void multiQuery_keepsDuplicateVariants_asMainDid() {
        RecordingChatModel model = RecordingChatModel.answering("1. same variant text\n2. same variant text");

        assertThat(new ArrayList<>(QueryTransformers.multiQuery(model).transform(ORIGINAL))).extracting(Query::text)
                .containsExactly("Does Candidate Alpha know Kafka?", "same variant text", "same variant text");
    }

    @Test
    void multiQuery_keepsTheOriginalFirstAndParsesNumberedVariants() {
        RecordingChatModel model = RecordingChatModel.answering(
                "1. Kafka experience of Candidate Alpha\n2) event streaming background\n3: ok\n4- message broker projects\n5. fifth variant here");

        List<Query> queries = new ArrayList<>(QueryTransformers.multiQuery(model).transform(ORIGINAL));

        assertThat(queries).extracting(Query::text).containsExactly(
                "Does Candidate Alpha know Kafka?",
                "Kafka experience of Candidate Alpha",
                "event streaming background",
                "message broker projects");
        // variants keep the tenant
        assertThat(queries).allSatisfy(q -> assertThat(TenantFilters.tenantOf(q)).isEqualTo(1L));
        // main's request: the instruction as the system message, "Query: <q>" as the user message
        assertThat(RecordingChatModel.system(model.requests.get(0)))
                .isEqualTo(QueryTransformers.SYSTEM_PROMPT)
                .startsWith("You are a query expansion assistant. Given a user query, generate exactly 3 alternative versions");
        assertThat(RecordingChatModel.user(model.requests.get(0))).isEqualTo("Query: Does Candidate Alpha know Kafka?");
    }

    @Test
    void multiQuery_failureYieldsTheOriginalOnly() {
        assertThat(QueryTransformers.multiQuery(RecordingChatModel.failing()).transform(ORIGINAL))
                .containsExactly(ORIGINAL);
    }

    @Test
    void hyde_emitsTheOriginalPlusAHydeFlaggedPassageQuery() {
        RecordingChatModel model = RecordingChatModel.answering("Candidate Alpha ran Kafka clusters at acme-widgets.");
        List<String> seen = new ArrayList<>();

        List<Query> queries = new ArrayList<>(new HydeQueryTransformer(model, seen::add).transform(ORIGINAL));

        assertThat(queries).hasSize(2);
        assertThat(queries.get(0)).isSameAs(ORIGINAL);
        assertThat(RagQueries.isHyde(queries.get(0))).isFalse();
        assertThat(queries.get(1).text()).isEqualTo("Candidate Alpha ran Kafka clusters at acme-widgets.");
        assertThat(RagQueries.isHyde(queries.get(1))).isTrue();
        assertThat(TenantFilters.tenantOf(queries.get(1))).isEqualTo(1L);
        assertThat(seen).containsExactly("Candidate Alpha ran Kafka clusters at acme-widgets.");
        assertThat(RecordingChatModel.system(model.requests.get(0))).startsWith("You expand search queries");
        assertThat(RecordingChatModel.user(model.requests.get(0))).isEqualTo("Does Candidate Alpha know Kafka?");
    }

    @Test
    void hyde_failureOrBlankYieldsTheOriginalOnly() {
        assertThat(new HydeQueryTransformer(RecordingChatModel.failing(), null).transform(ORIGINAL)).containsExactly(ORIGINAL);
        assertThat(new HydeQueryTransformer(RecordingChatModel.answering("  "), null).transform(ORIGINAL)).containsExactly(ORIGINAL);
    }
}
