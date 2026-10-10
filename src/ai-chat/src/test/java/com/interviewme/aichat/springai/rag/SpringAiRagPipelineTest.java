package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import com.interviewme.aichat.springai.rag.RagTestKit.ScriptedChatModel;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-028 (C12) — the pipeline end to end over mocked repositories: braces in the
 * context never reach a template renderer, the chat-attached advisor form yields the same
 * {@code rag_context} with the user text unchanged, and the ADVANCED_FULL path records main's
 * stages.
 */
class SpringAiRagPipelineTest {

    static final String BRACES = "Candidate Alpha wrote {json} and {{x}} <x> at acme-widgets.";

    private static ContentEmbeddingRepository ceRepo() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        ContentEmbedding ce = new ContentEmbedding();
        ce.setId(1L);
        ce.setTenantId(1L);
        ce.setContentType(ContentType.SKILL);
        ce.setContentId(101L);
        ce.setContentText(BRACES);
        when(repo.findTopKBySimilarity(eq(1L), anyString(), anyInt(), anyDouble())).thenReturn(List.of(ce));
        return repo;
    }

    private static DocumentChunkRepository chunkRepo() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        DocumentChunk c = new DocumentChunk();
        c.setId(5L);
        c.setTenantId(1L);
        c.setContentType(ContentType.JOB);
        c.setContentId(102L);
        c.setChunkText("Candidate Alpha led the Kafka platform team.");
        when(repo.findByBm25(eq(1L), anyString(), anyInt())).thenReturn(List.of(c));
        return repo;
    }

    @Test
    void bracesInTheContext_survive_retrievalRenderingAndLlmSideCalls() {
        ScriptedChatModel echo = new ScriptedChatModel(p -> p.getUserMessage().getText());
        RagTestKit kit = new RagTestKit(ceRepo(), chunkRepo(), new FakeEmbeddingModel(), echo, new AiProperties());

        String context = kit.ragService().retrieveWithStrategy(1L, "Kafka?", RagStrategy.HYBRID_RERANK);
        String compressed = kit.compression.compress(1L, "Kafka?", (BRACES + " ").repeat(20));

        assertThat(context).isEqualTo("--- JOB ---\nCandidate Alpha led the Kafka platform team.\n\n"
                + "--- SKILL ---\n" + BRACES + "\n\n");
        assertThat(echo.prompts).isNotEmpty();
        assertThat(compressed).contains("{json}", "{{x}}", "<x>");
    }

    @Test
    void attachedAdvisorForm_putsTheSameContextInRagContext_andLeavesTheUserTextUnchanged() {
        RagTestKit kit = new RagTestKit(ceRepo(), chunkRepo(), new FakeEmbeddingModel(), ScriptedChatModel.failing(),
                new AiProperties());
        String viaPipeline = kit.ragService().retrieveWithStrategy(1L, "Kafka {platform}?", RagStrategy.HYBRID);
        RetrievalAugmentationAdvisor advisor = kit.advisorRegistry().advisor(RagStrategy.HYBRID);

        ChatClientRequest request = ChatClientRequest.builder()
                .prompt(new Prompt(new UserMessage("Kafka {platform}?")))
                .context(AdvisorRegistry.params(1L, 20, null))
                .build();
        ChatClientRequest augmented = advisor.before(request, null);

        assertThat(augmented.prompt().getUserMessage().getText()).isEqualTo("Kafka {platform}?");
        assertThat(augmented.context().get(RagQueryContext.RAG_CONTEXT)).isEqualTo(viaPipeline);
        assertThat((List<?>) augmented.context().get(RetrievalAugmentationAdvisor.DOCUMENT_CONTEXT)).hasSize(2);
    }

    @Test
    void emptyRetrieval_rendersTheSentinel_inBothForms() {
        RagTestKit kit = new RagTestKit(mock(ContentEmbeddingRepository.class), mock(DocumentChunkRepository.class),
                new FakeEmbeddingModel(), ScriptedChatModel.failing(), new AiProperties());
        Query q = new Query("q", List.of(), new java.util.HashMap<>());

        kit.augmenter.augment(q, new ArrayList<Document>());

        assertThat(q.context().get(RagQueryContext.RAG_CONTEXT)).isEqualTo("No specific information available.");
        assertThat(kit.ragService().retrieveContext(1L, "q")).isEqualTo("No specific information available.");
    }

    @Test
    void advancedFull_recordsMainsStages() {
        // Every LLM side-call answers with one line: multi-query adds it as one variant (main's
        // parser), re-rank finds no scores (fused order), the short context skips the compression call.
        ScriptedChatModel model = ScriptedChatModel.replying("No relevant information found.");
        AiProperties props = new AiProperties();
        props.getRag().setHydeEnabled(true);
        RagTestKit kit = new RagTestKit(ceRepo(), chunkRepo(), new FakeEmbeddingModel(), model, props);
        RagTrace trace = new RagTrace();

        String context = kit.ragService().retrieveWithStrategy(1L, "Kafka?", RagStrategy.ADVANCED_FULL, trace,
                RagOptions.defaults());

        RagTraceDto dto = trace.toDto(false);
        assertThat(dto.resolvedPath()).isEqualTo("ADVANCED_FULL");
        assertThat(dto.stageLatencies()).containsKeys("multiQuery", "hyde", "lexical", "embedding", "vector",
                "retrieval", "rerank", "graph", "compression");
        assertThat(dto.multiQueryVariants()).containsExactly("Kafka?", "No relevant information found.");
        assertThat(dto.hydeUsed()).isTrue();
        assertThat(context).isEqualTo("--- JOB ---\nCandidate Alpha led the Kafka platform team.\n\n"
                + "--- SKILL ---\n" + BRACES + "\n\n");
    }

    @Test
    void advancedFull_compressionSentinel_keepsTheRawContext() {
        ContentEmbeddingRepository ce = mock(ContentEmbeddingRepository.class);
        ContentEmbedding row = new ContentEmbedding();
        row.setId(1L);
        row.setTenantId(1L);
        row.setContentType(ContentType.STORY);
        row.setContentId(40L);
        row.setContentText("Candidate Alpha shipped a synthetic widget ledger. ".repeat(20));
        when(ce.findTopKBySimilarity(eq(1L), anyString(), anyInt(), anyDouble())).thenReturn(List.of(row));
        RagTestKit kit = new RagTestKit(ce, mock(DocumentChunkRepository.class), new FakeEmbeddingModel(),
                ScriptedChatModel.replying("No relevant information found."), new AiProperties());
        RagTrace trace = new RagTrace();

        String context = kit.ragService().retrieveWithStrategy(1L, "ledger?", RagStrategy.ADVANCED_FULL, trace,
                RagOptions.defaults());

        assertThat(trace.toDto(false).warnings()).contains("compressionEmptied:rawContextUsed");
        assertThat(context).isEqualTo("--- STORY ---\n" + row.getContentText() + "\n\n");
    }

    @Test
    void defaultChain_withAFailingRepository_degradesToSimple() {
        ContentEmbeddingRepository ce = ceRepo();
        DocumentChunkRepository chunks = mock(DocumentChunkRepository.class);
        when(chunks.findByBm25(anyLong(), anyString(), anyInt())).thenThrow(new IllegalStateException("db down"));
        RagTestKit kit = new RagTestKit(ce, chunks, new FakeEmbeddingModel(), ScriptedChatModel.failing(),
                new AiProperties());
        RagTrace trace = new RagTrace();

        String context = kit.ragService().retrieveContext(1L, "Kafka?", trace);

        RagTraceDto dto = trace.toDto(false);
        assertThat(dto.resolvedPath()).isEqualTo("SIMPLE");
        assertThat(dto.fallbackUsed()).isTrue();
        assertThat(dto.fallbackReason()).isEqualTo("hybrid failed: db down");
        assertThat(context).isEqualTo("--- SKILL ---\n" + BRACES + "\n\n");
    }

    @Test
    void routingFallback_usedWhenOllamaIsConfigured() {
        ContentEmbeddingRepository ce = mock(ContentEmbeddingRepository.class);
        ContentEmbedding row = new ContentEmbedding();
        row.setId(3L);
        row.setTenantId(1L);
        row.setContentType(ContentType.PROJECT);
        row.setContentId(30L);
        row.setContentText("widget ledger");
        when(ce.findTopKBySimilarityAndType(eq(1L), anyString(), eq("PROJECT"), anyInt(), anyDouble()))
                .thenReturn(List.of(row));
        DocumentChunkRepository chunks = mock(DocumentChunkRepository.class);
        when(chunks.findByBm25(anyLong(), anyString(), anyInt())).thenThrow(new IllegalStateException("db down"));
        AiProperties props = new AiProperties();
        props.getOllama().setBaseUrl("http://ollama.invalid:11434");
        RagTestKit kit = new RagTestKit(ce, chunks, new FakeEmbeddingModel(), ScriptedChatModel.replying("3"), props);
        RagTrace trace = new RagTrace();

        String context = kit.ragService().retrieveContext(1L, "Which projects?", trace);

        assertThat(trace.toDto(false).resolvedPath()).isEqualTo("QUERY_ROUTING");
        assertThat(context).isEqualTo("--- PROJECT ---\nwidget ledger\n\n");
    }
}
