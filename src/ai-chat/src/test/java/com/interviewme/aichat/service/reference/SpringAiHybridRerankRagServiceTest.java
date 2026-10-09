package com.interviewme.aichat.service.reference;

import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.rag.RagTestKit.ScriptedChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-027 — twin of {@link BasicHybridRerankRagServiceTest}: same fixture, same
 * expected order, through the Spring AI reference implementation (DocumentRetriever lanes,
 * RRF DocumentJoiner, ChatClient re-rank).
 */
class SpringAiHybridRerankRagServiceTest {

    private DocumentChunk chunk(long id, String text) {
        DocumentChunk c = new DocumentChunk();
        c.setId(id);
        c.setChunkText(text);
        return c;
    }

    private static LlmRouterService routerOver(ScriptedChatModel model) {
        LlmRouterService llm = mock(LlmRouterService.class);
        when(llm.chatClient(nullable(String.class), nullable(String.class)))
                .thenAnswer(inv -> ChatClient.builder(model).build());
        return llm;
    }

    @Test
    void rrfRanksDocPresentInBothLanesFirst() {
        // lexical: A(1) B(2) C(3) — semantic: B(1) C(2) D(3)
        List<String> fused = SpringAiHybridRerankRagService.fuseByRrf(
            List.of(chunk(1, "A"), chunk(2, "B"), chunk(3, "C")),
            List.of(chunk(2, "B"), chunk(3, "C"), chunk(4, "D")));

        assertThat(fused).containsExactly("B", "C", "A", "D");
    }

    @Test
    void parseScoresExtractsIndexScorePairsAndCapsAtTen() {
        Map<Integer, Double> notas =
            SpringAiHybridRerankRagService.parseScores("[0]: 8.5\n[1]: 3\n[2]: 99");

        assertThat(notas)
            .containsEntry(0, 8.5)
            .containsEntry(1, 3.0)
            .containsEntry(2, 10.0);
    }

    @Test
    void retrieveReordersByLlmScore() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        EmbeddingModel embedding = mock(EmbeddingModel.class);
        ScriptedChatModel model = ScriptedChatModel.replying("[0]: 2\n[1]: 5\n[2]: 9");
        var service = new SpringAiHybridRerankRagService(repo, embedding, routerOver(model));

        when(repo.findByBm25(eq(1L), anyString(), anyInt()))
            .thenReturn(List.of(chunk(1, "sobre Java"), chunk(2, "sobre Kafka")));
        when(embedding.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f});
        when(repo.findByVectorSimilarity(eq(1L), anyString(), anyInt(), anyDouble()))
            .thenReturn(List.of(chunk(3, "sobre lideranca")));

        // RRF ties Java (lex #1) with lideranca (sem #1) at 1/61 each; first-seen order
        // gives [Java, lideranca, Kafka]. The LLM then promotes index 2 (Kafka).
        List<String> top = service.retrieve(1L, "ele sabe Kafka?", 2);

        assertThat(top).containsExactly("sobre Kafka", "sobre lideranca");
        assertThat(model.prompts).hasSize(1);
        assertThat(model.prompts.get(0).getUserMessage().getText())
            .contains("[0] sobre Java", "[1] sobre lideranca", "[2] sobre Kafka");
    }

    @Test
    void retrieveKeepsRrfOrderWhenLlmScoringFails() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        EmbeddingModel embedding = mock(EmbeddingModel.class);
        var service = new SpringAiHybridRerankRagService(repo, embedding, routerOver(ScriptedChatModel.failing()));

        when(repo.findByBm25(eq(1L), anyString(), anyInt()))
            .thenReturn(List.of(chunk(1, "sobre Java"), chunk(2, "sobre Kafka")));
        when(embedding.embed(anyString())).thenReturn(new float[]{0.1f, 0.2f});
        when(repo.findByVectorSimilarity(eq(1L), anyString(), anyInt(), anyDouble()))
            .thenReturn(List.of(chunk(3, "sobre lideranca")));

        List<String> top = service.retrieve(1L, "ele sabe Kafka?", 2);

        assertThat(top).containsExactly("sobre Java", "sobre lideranca");
    }
}
