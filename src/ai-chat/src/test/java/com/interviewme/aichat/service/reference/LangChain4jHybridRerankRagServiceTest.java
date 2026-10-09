package com.interviewme.aichat.service.reference;

import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.RecordingChatModel;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.router;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-027 — twin of {@link BasicHybridRerankRagServiceTest}: same fixture, same expected
 * order, through the LangChain4j reference implementation.
 */
class LangChain4jHybridRerankRagServiceTest {

    private DocumentChunk chunk(long id, String text) {
        DocumentChunk c = new DocumentChunk();
        c.setId(id);
        c.setChunkText(text);
        return c;
    }

    private DocumentChunkRepository repo() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        when(repo.findByBm25(eq(1L), anyString(), anyInt()))
            .thenReturn(List.of(chunk(1, "sobre Java"), chunk(2, "sobre Kafka")));
        when(repo.findByVectorSimilarity(eq(1L), anyString(), anyInt(), anyDouble()))
            .thenReturn(List.of(chunk(3, "sobre lideranca")));
        return repo;
    }

    @Test
    void retrieveReordersByLlmScore() {
        // RRF ties Java (lex #1) with lideranca (sem #1) at 1/61 each; stable sort
        // gives [Java, lideranca, Kafka]. The LLM then promotes index 2 (Kafka).
        var service = new LangChain4jHybridRerankRagService(repo(), new FakeEmbeddingModel(),
                router(RecordingChatModel.answering("[0]: 2\n[1]: 5\n[2]: 9")));

        assertThat(service.retrieve(1L, "ele sabe Kafka?", 2)).containsExactly("sobre Kafka", "sobre lideranca");
    }

    @Test
    void retrieveKeepsRrfOrderWhenLlmScoringFails() {
        var service = new LangChain4jHybridRerankRagService(repo(), new FakeEmbeddingModel(),
                router(RecordingChatModel.failing()));

        // RRF order preserved: Java and lideranca tie at 1/61, Kafka's 1/62 is cut by topK=2.
        assertThat(service.retrieve(1L, "ele sabe Kafka?", 2)).containsExactly("sobre Java", "sobre lideranca");
    }

    @Test
    void theQueryIsEmbeddedWithTheNomicQueryPrefix() {
        FakeEmbeddingModel embeddings = new FakeEmbeddingModel();
        new LangChain4jHybridRerankRagService(repo(), embeddings, router(RecordingChatModel.failing()))
                .retrieve(1L, "ele sabe Kafka?", 2);

        assertThat(embeddings.seenTexts()).containsExactly("search_query: ele sabe Kafka?");
    }
}
