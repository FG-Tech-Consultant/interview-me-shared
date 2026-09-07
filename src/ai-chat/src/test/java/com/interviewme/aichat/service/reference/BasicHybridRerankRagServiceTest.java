package com.interviewme.aichat.service.reference;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.LlmRouterService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 042 — proves the talk reference implementation behaves: RRF fusion
 * ranks a doc present in both lanes first, LLM scores reorder the fused list,
 * and a scoring failure preserves RRF order.
 */
class BasicHybridRerankRagServiceTest {

    private DocumentChunk chunk(long id, String text) {
        DocumentChunk c = new DocumentChunk();
        c.setId(id);
        c.setChunkText(text);
        return c;
    }

    @Test
    void rrfRanksDocPresentInBothLanesFirst() {
        // lexical: A(1) B(2) C(3) — semantic: B(1) C(2) D(3)
        List<String> fused = BasicHybridRerankRagService.fuseByRrf(
            List.of(chunk(1, "A"), chunk(2, "B"), chunk(3, "C")),
            List.of(chunk(2, "B"), chunk(3, "C"), chunk(4, "D")));

        // B: 1/62 + 1/61 beats A's single 1/61; C's two lower ranks beat A too
        assertThat(fused).containsExactly("B", "C", "A", "D");
    }

    @Test
    void parseScoresExtractsIndexScorePairsAndCapsAtTen() {
        Map<Integer, Double> notas =
            BasicHybridRerankRagService.parseScores("[0]: 8.5\n[1]: 3\n[2]: 99");

        assertThat(notas)
            .containsEntry(0, 8.5)
            .containsEntry(1, 3.0)
            .containsEntry(2, 10.0);
    }

    @Test
    void retrieveReordersByLlmScore() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        EmbeddingClient embedding = mock(EmbeddingClient.class);
        LlmRouterService llm = mock(LlmRouterService.class);
        var service = new BasicHybridRerankRagService(repo, embedding, llm);

        when(repo.findByBm25(eq(1L), anyString(), anyInt()))
            .thenReturn(List.of(chunk(1, "sobre Java"), chunk(2, "sobre Kafka")));
        when(embedding.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f});
        when(repo.findByVectorSimilarity(eq(1L), anyString(), anyInt(), anyDouble()))
            .thenReturn(List.of(chunk(3, "sobre lideranca")));

        // RRF ties Java (lex #1) with lideranca (sem #1) at 1/61 each; stable sort
        // gives [Java, lideranca, Kafka]. The LLM then promotes index 2 (Kafka).
        LlmResponse response = new LlmResponse("[0]: 2\n[1]: 5\n[2]: 9", 10, "fake", "fake-model", 5L);
        when(llm.completeWithRequest(eq(1L), anyString(), anyList()))
            .thenReturn(new LlmCompletionResult(null, response));

        List<String> top = service.retrieve(1L, "ele sabe Kafka?", 2);

        assertThat(top).containsExactly("sobre Kafka", "sobre lideranca");
    }

    @Test
    void retrieveKeepsRrfOrderWhenLlmScoringFails() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        EmbeddingClient embedding = mock(EmbeddingClient.class);
        LlmRouterService llm = mock(LlmRouterService.class);
        var service = new BasicHybridRerankRagService(repo, embedding, llm);

        when(repo.findByBm25(eq(1L), anyString(), anyInt()))
            .thenReturn(List.of(chunk(1, "sobre Java"), chunk(2, "sobre Kafka")));
        when(embedding.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f});
        when(repo.findByVectorSimilarity(eq(1L), anyString(), anyInt(), anyDouble()))
            .thenReturn(List.of(chunk(3, "sobre lideranca")));
        when(llm.completeWithRequest(anyLong(), anyString(), anyList()))
            .thenThrow(new RuntimeException("LLM down"));

        List<String> top = service.retrieve(1L, "ele sabe Kafka?", 2);

        // RRF order preserved: Java and lideranca tie at 1/61 (stable sort keeps
        // insertion order), Kafka's 1/62 comes third and is cut by topK=2.
        assertThat(top).containsExactly("sobre Java", "sobre lideranca");
    }
}
