package com.interviewme.aichat.lc4j.rerank;

import com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.RecordingChatModel;
import com.interviewme.aichat.lc4j.rag.RagQueries;
import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.aggregator.ContentAggregator;
import dev.langchain4j.rag.content.aggregator.ReRankingContentAggregator;
import dev.langchain4j.rag.query.Query;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.router;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 L-028 — the LLM re-ranker behind LangChain4j's {@code ReRankingContentAggregator}:
 * scores reorder the fused list, a failing scoring call keeps the RRF order, and the compression
 * step falls back to the raw context on the sentinel.
 */
class Lc4jRerankFallbackTest {

    private static Content doc(String text) {
        return Content.from(TextSegment.from(text, Metadata.from("id", text)));
    }

    private static List<String> rerank(LlmRouterService router, List<Content> fused, int topK) {
        Map<Query, Collection<List<Content>>> in = new LinkedHashMap<>();
        in.put(RagQueries.query("does Candidate Alpha know Kafka?", 1L), List.of(fused));
        return ReRankingContentAggregator.builder()
                .scoringModel(new LlmScoringModel(router, () -> "ollama"))
                .maxResults(topK)
                .build()
                .aggregate(in).stream().map(c -> c.textSegment().text()).toList();
    }

    @Test
    void scoresReorderTheFusedList() {
        RecordingChatModel model = RecordingChatModel.answering("[0]: 2\n[1]: 5\n[2]: 9");

        List<String> top = rerank(router(model), List.of(doc("about Java"), doc("about leadership"), doc("about Kafka")), 2);

        assertThat(top).containsExactly("about Kafka", "about leadership");
        assertThat(RecordingChatModel.system(model.requests.get(0)))
                .isEqualTo("You are a relevance scoring system. Output only scores, nothing else.");
        assertThat(RecordingChatModel.user(model.requests.get(0)))
                .startsWith("Rate the relevance of each document to the query on a scale of 0-10.\n"
                        + "Query: does Candidate Alpha know Kafka?\n\n[0] about Java\n\n");
    }

    @Test
    void scoringFailure_keepsTheRrfOrder() {
        List<String> top = rerank(router(RecordingChatModel.failing()),
                List.of(doc("first"), doc("second"), doc("third")), 2);

        assertThat(top).containsExactly("first", "second");
    }

    @Test
    void unscoredIndicesTieAtZeroAndKeepFusedOrder_restAppendedAfterTheBatch() {
        List<Content> fused = new ArrayList<>();
        IntStream.range(0, 12).forEach(i -> fused.add(doc("doc-" + i)));
        // only index 3 gets a score; 0..9 are the batch, 10 and 11 go after it
        RecordingChatModel model = RecordingChatModel.answering("[3]: 7");

        List<String> top = rerank(router(model), fused, 12);

        assertThat(top).containsExactly("doc-3", "doc-0", "doc-1", "doc-2", "doc-4", "doc-5", "doc-6", "doc-7",
                "doc-8", "doc-9", "doc-10", "doc-11");
        assertThat(RecordingChatModel.user(model.requests.get(0))).contains("[9] doc-9").doesNotContain("[10]");
    }

    @Test
    void singleCandidate_isNotSentToTheModel() {
        RecordingChatModel model = RecordingChatModel.answering("[0]: 1");

        assertThat(rerank(router(model), List.of(doc("only")), 5)).containsExactly("only");
        assertThat(model.requests).isEmpty();
    }

    @Test
    void scoreParsingCapsAtTen() {
        assertThat(LlmScoringModel.parseScores("[0]: 8.5\n[1]: 3\n[2]: 99"))
                .containsEntry(0, 8.5).containsEntry(1, 3.0).containsEntry(2, 10.0);
    }

    // ── compression ─────────────────────────────────────────────────────────

    private static final String LONG = "Candidate Alpha led the Kafka platform team at acme-widgets. ".repeat(12);

    private static List<Content> compress(RecordingChatModel model, List<CompressingContentAggregator.Outcome> outcomes) {
        ContentAggregator passthrough = in -> List.of(doc(LONG));
        CompressingContentAggregator aggregator = new CompressingContentAggregator(passthrough, router(model),
                contents -> contents.get(0).textSegment().text(),
                new CompressingContentAggregator.Hooks() {
                    @Override
                    public boolean active() {
                        return true;
                    }

                    @Override
                    public void onOutcome(CompressingContentAggregator.Outcome outcome, long elapsedMs) {
                        outcomes.add(outcome);
                    }
                });
        Map<Query, Collection<List<Content>>> in = new LinkedHashMap<>();
        in.put(RagQueries.query("what did Candidate Alpha lead?", 1L), List.of());
        return aggregator.aggregate(in);
    }

    @Test
    void compression_replacesTheContextWithTheModelOutput() {
        List<CompressingContentAggregator.Outcome> outcomes = new ArrayList<>();

        List<Content> out = compress(RecordingChatModel.answering("Led the Kafka platform team."), outcomes);

        assertThat(out).hasSize(1);
        assertThat(CompressingContentAggregator.isCompressed(out.get(0))).isTrue();
        assertThat(out.get(0).textSegment().text()).isEqualTo("Led the Kafka platform team.");
        assertThat(outcomes.get(0).rawKept()).isFalse();
    }

    @Test
    void compressionSentinel_fallsBackToTheRawContext() {
        List<CompressingContentAggregator.Outcome> outcomes = new ArrayList<>();

        List<Content> out = compress(RecordingChatModel.answering("No relevant information found."), outcomes);

        assertThat(out).extracting(c -> c.textSegment().text()).containsExactly(LONG);
        assertThat(CompressingContentAggregator.isCompressed(out.get(0))).isFalse();
        assertThat(outcomes.get(0).rawKept()).isTrue();
    }

    @Test
    void compressionFailure_keepsTheRawContext() {
        List<Content> out = compress(RecordingChatModel.failing(), new ArrayList<>());

        assertThat(out).extracting(c -> c.textSegment().text()).containsExactly(LONG);
    }

    @Test
    void compressionFailureOnAHugeContext_truncatesAt3000() {
        CompressingContentAggregator aggregator = new CompressingContentAggregator(in -> List.of(), 
                router(RecordingChatModel.failing()), c -> "", () -> true);
        String huge = "x".repeat(5000);

        assertThat(aggregator.compress("q", huge)).isEqualTo("x".repeat(3000) + "\n[truncated]");
        assertThat(aggregator.compress("q", "short")).isEqualTo("short");
    }
}
