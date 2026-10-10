package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouterConfig;
import com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.RecordingChatModel;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagTrace;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.data.segment.TextSegment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.ce;
import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.chunk;
import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.router;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-028 — the LangChain4j RAG pipeline end to end over mocked repositories: fallback chain
 * and trace paths, graph context, the ADVANCED_FULL stages (multi-query, HyDE with the DOCUMENT
 * prefix on the content lane, re-rank, compression) and the system-slot injection. Synthetic data:
 * tenant 1 = Candidate Alpha.
 */
class Lc4jRagPipelineTest {

    private static final String Q = "Does Candidate Alpha know Kafka?";

    private ContentEmbeddingRepository ceRepo;
    private DocumentChunkRepository chunkRepo;
    private GraphRagService graph;
    private AiProperties ai;
    private FakeEmbeddingModel embeddings;

    @BeforeEach
    void setUp() {
        ceRepo = mock(ContentEmbeddingRepository.class);
        chunkRepo = mock(DocumentChunkRepository.class);
        graph = mock(GraphRagService.class);
        ai = new AiProperties();
        embeddings = new FakeEmbeddingModel();
        when(chunkRepo.findByBm25(eq(1L), anyString(), anyInt()))
                .thenReturn(List.of(chunk(11, 1, ContentType.SKILL, 10, null, "Kafka streaming at acme-widgets")));
        when(ceRepo.findTopKBySimilarity(eq(1L), anyString(), anyInt(), anyDouble()))
                .thenReturn(List.of(ce(21, 1, ContentType.JOB, 20, "Platform lead at acme-widgets")));
        when(graph.enrichWithGraphContext(anyString(), anyList()))
                .thenReturn(new GraphRagService.GraphContext(Set.of("kafka"), Map.of(), Set.of()));
        when(graph.buildGraphContextString(any())).thenReturn("--- Graph Context ---\nKafka relates to streaming\n");
    }

    private LangChain4jRagPipeline pipeline(LlmRouterService router, boolean withRouting) {
        ContentEmbeddingStore ceStore = new ContentEmbeddingStore(ceRepo);
        var routing = withRouting ? ProfileQueryRouterConfig.build(router.chatModel("ollama", null), ceRepo, embeddings, 10, 0.25) : null;
        return new LangChain4jRagPipeline(ai, router, new AugmentorRegistry(ai, router, graph, ceStore,
                new DocumentChunkStore(chunkRepo), chunkRepo, embeddings, routing));
    }

    /** A model that answers each RAG side-call by its system prompt. */
    private static RecordingChatModel scripted(Function<ChatRequest, String> rerank) {
        return new RecordingChatModel(r -> {
            String system = RecordingChatModel.system(r);
            String user = RecordingChatModel.user(r);
            if (system != null && system.startsWith("You are a query expansion assistant")) return "1. Kafka experience of Alpha";
            if (system == null && user.startsWith("Based on the user query")) return "1";
            if (system.startsWith("You expand search queries")) return "Alpha operated Kafka clusters.";
            if (system.startsWith("You are a relevance scoring system")) return rerank.apply(r);
            if (system.startsWith("You are a context compression assistant")) return "COMPRESSED: Alpha knows Kafka.";
            throw new IllegalStateException("unexpected call");
        });
    }

    @Test
    void defaultPath_isHybridGraphWithRerank_contextHasBlocksThenGraph() {
        RecordingChatModel model = scripted(r -> "[0]: 3\n[1]: 9");
        RagTrace trace = new RagTrace();

        String context = pipeline(router(model), false).retrieveContext(1L, Q, trace, RagOptions.defaults());

        assertThat(trace.getResolvedPath()).isEqualTo("HYBRID_GRAPH_RERANK");
        assertThat(trace.isFallbackUsed()).isFalse();
        // re-rank promoted the second fused candidate
        assertThat(context).isEqualTo("--- JOB ---\nPlatform lead at acme-widgets\n\n"
                + "--- SKILL ---\nKafka streaming at acme-widgets\n\n"
                + "--- Graph Context ---\nKafka relates to streaming\n\n");
    }

    @Test
    void graphFailure_fallsBackToHybrid() {
        when(graph.enrichWithGraphContext(anyString(), anyList())).thenThrow(new IllegalStateException("graph down"));
        RagTrace trace = new RagTrace();

        String context = pipeline(router(RecordingChatModel.failing()), false).retrieveContext(1L, Q, trace, RagOptions.defaults());

        assertThat(trace.getResolvedPath()).isEqualTo("HYBRID_RERANK");
        assertThat(trace.isFallbackUsed()).isTrue();
        assertThat(trace.getFallbackReason()).isEqualTo("hybridGraph failed: graph down");
        assertThat(context).isEqualTo("--- SKILL ---\nKafka streaming at acme-widgets\n\n"
                + "--- JOB ---\nPlatform lead at acme-widgets\n\n");
    }

    @Test
    void hybridFailures_fallBackToQueryRoutingWhenConfigured() {
        when(chunkRepo.findByBm25(anyLong(), anyString(), anyInt())).thenThrow(new IllegalStateException("tsquery down"));
        when(ceRepo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("SKILL"), anyInt(), anyDouble()))
                .thenReturn(List.of(ce(1, 1, ContentType.SKILL, 10, "Kafka, Java")));
        RagTrace trace = new RagTrace();

        String context = pipeline(router(scripted(r -> "")), true).retrieveContext(1L, Q, trace, RagOptions.defaults());

        assertThat(trace.getResolvedPath()).isEqualTo("QUERY_ROUTING");
        assertThat(trace.getFallbackReason()).isEqualTo("hybrid failed: tsquery down");
        assertThat(context).isEqualTo("--- SKILL ---\nKafka, Java\n\n");
    }

    @Test
    void failingStrategy_degradesToSimple() {
        when(chunkRepo.findByBm25(anyLong(), anyString(), anyInt())).thenThrow(new IllegalStateException("tsquery down"));
        RagTrace trace = new RagTrace();

        String context = pipeline(router(RecordingChatModel.failing()), false)
                .retrieveWithStrategy(1L, Q, RagStrategy.HYBRID, trace, RagOptions.defaults());

        assertThat(trace.getResolvedPath()).isEqualTo("SIMPLE");
        assertThat(trace.getFallbackReason()).isEqualTo("strategy HYBRID failed: tsquery down");
        assertThat(context).isEqualTo("--- JOB ---\nPlatform lead at acme-widgets\n\n");
    }

    @Test
    void advancedFull_runsMultiQueryHydeRerankAndCompression() {
        RecordingChatModel model = scripted(r -> "[0]: 5\n[1]: 5");
        // over 500 chars of raw context, so the compression LLM runs (main skips it below that)
        when(chunkRepo.findByBm25(eq(1L), anyString(), anyInt()))
                .thenReturn(List.of(chunk(11, 1, ContentType.SKILL, 10, null, "Kafka streaming at acme-widgets. ".repeat(20))));
        RagTrace trace = new RagTrace();

        String context = pipeline(router(model), false).retrieveWithStrategy(1L, Q, RagStrategy.ADVANCED_FULL, trace,
                new RagOptions(true, false, false));

        assertThat(context).isEqualTo("COMPRESSED: Alpha knows Kafka.");
        // the question is embedded once with the QUERY prefix, the HyDE passage with the DOCUMENT prefix
        assertThat(embeddings.seenTexts()).contains("search_query: " + Q, "search_document: Alpha operated Kafka clusters.");
        assertThat(embeddings.seenTexts().stream().filter(t -> t.equals("search_query: " + Q))).hasSize(1);
        assertThat(model.requests).extracting(r -> {
            String s = RecordingChatModel.system(r);
            return s != null ? s.substring(0, 20) : RecordingChatModel.user(r).substring(0, 20);
        }).containsExactly("You are a query expa", "You expand search qu", "You are a relevance ", "You are a context co");
        // compression input = raw blocks + graph context
        assertThat(RecordingChatModel.user(model.requests.get(3)))
                .startsWith("Query: " + Q + "\n\nDocuments:\n--- SKILL ---\n")
                .contains("--- Graph Context ---");
    }

    @Test
    void advancedFull_aVariantRepeatingTheQuestion_isRetrievedAndEmbeddedAgain_asMainDid() {
        // main ran one hybrid retrieval (one query embedding) per multi-query entry, duplicates included
        RecordingChatModel model = new RecordingChatModel(r -> {
            String s = RecordingChatModel.system(r);
            if (s != null && s.startsWith("You are a query expansion assistant")) return "1. " + Q;
            if (s != null && s.startsWith("You are a relevance scoring system")) return "[0]: 5";
            return "";
        });

        pipeline(router(model), false).retrieveWithStrategy(1L, Q, RagStrategy.ADVANCED_FULL, new RagTrace(),
                new RagOptions(false, false, true));

        assertThat(embeddings.seenTexts().stream().filter(t -> t.equals("search_query: " + Q))).hasSize(2);
    }

    @Test
    void advancedFull_compressionSentinel_keepsTheRawContext() {
        RecordingChatModel model = new RecordingChatModel(r -> {
            String s = RecordingChatModel.system(r);
            return s != null && s.startsWith("You are a context compression") ? "No relevant information found." : "";
        });
        when(chunkRepo.findByBm25(eq(1L), anyString(), anyInt()))
                .thenReturn(List.of(chunk(11, 1, ContentType.SKILL, 10, null, "Kafka streaming at acme-widgets. ".repeat(20))));
        RagTrace trace = new RagTrace();

        String context = pipeline(router(model), false).retrieveWithStrategy(1L, Q, RagStrategy.ADVANCED_FULL, trace,
                RagOptions.defaults());

        assertThat(context).startsWith("--- SKILL ---\nKafka streaming").contains("--- Graph Context ---");
        assertThat(trace.getWarnings()).contains("compressionEmptied:rawContextUsed");
    }

    @Test
    void parentChunk_isExpandedAndTheSourceDeduplicated() {
        when(chunkRepo.findByBm25(eq(1L), anyString(), anyInt())).thenReturn(List.of(
                chunk(14, 1, ContentType.EDUCATION, 50, 19L, "child slice"),
                chunk(15, 1, ContentType.EDUCATION, 50, 19L, "second child slice")));
        when(chunkRepo.findById(19L)).thenReturn(java.util.Optional.of(
                chunk(19, 1, ContentType.EDUCATION, 50, null, "full education entry")));
        when(ceRepo.findTopKBySimilarity(anyLong(), anyString(), anyInt(), anyDouble())).thenReturn(List.of());

        String context = pipeline(router(RecordingChatModel.failing()), false)
                .retrieveWithStrategy(1L, Q, RagStrategy.HYBRID, new RagTrace(), RagOptions.defaults());

        assertThat(context).isEqualTo("--- EDUCATION ---\nfull education entry\n\n");
    }

    @Test
    void withoutEmbeddingModel_simpleReturnsTheSentinel() {
        ContentEmbeddingStore ceStore = new ContentEmbeddingStore(ceRepo);
        LlmRouterService router = router(RecordingChatModel.failing());
        LangChain4jRagPipeline p = new LangChain4jRagPipeline(ai, router, new AugmentorRegistry(ai, router, graph,
                ceStore, new DocumentChunkStore(chunkRepo), chunkRepo, null, null));
        RagTrace trace = new RagTrace();

        assertThat(p.retrieveWithStrategy(1L, Q, RagStrategy.SIMPLE, trace, RagOptions.defaults()))
                .isEqualTo("No specific information available.");
        assertThat(trace.getWarnings()).contains("noEmbeddingClient");
        // hybrid still works lexically
        assertThat(p.retrieveWithStrategy(1L, Q, RagStrategy.HYBRID, new RagTrace(), RagOptions.defaults()))
                .isEqualTo("--- SKILL ---\nKafka streaming at acme-widgets\n\n");
    }

    @Test
    void injector_leavesTheUserMessageUnchanged() {
        RagContextRenderer renderer = new RagContextRenderer(graph);
        SystemPromptContentInjector injector = new SystemPromptContentInjector(renderer, false);
        UserMessage message = UserMessage.from(Q);
        Content content = Content.from(TextSegment.from("Kafka", com.interviewme.aichat.lc4j.retrieval.RagSegments
                .contentEmbeddingMetadata(1L, "SKILL", 10L)));

        try (RagRun.Scope scope = RagRun.open(1L, Q, new RagTrace(), RagOptions.defaults(), false, null)) {
            assertThat(injector.inject(List.of(content), message)).isSameAs(message);
            assertThat(scope.run().context()).isEqualTo("--- SKILL ---\nKafka\n\n");
        }
    }
}
