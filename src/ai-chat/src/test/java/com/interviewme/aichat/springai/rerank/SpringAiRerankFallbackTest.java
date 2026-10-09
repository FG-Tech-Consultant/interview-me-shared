package com.interviewme.aichat.springai.rerank;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import com.interviewme.aichat.springai.rag.RagTestKit;
import com.interviewme.aichat.springai.rag.RagTestKit.ScriptedChatModel;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spec 053 S-028 (C11) — the LLM re-rank post-processor: main's prompt and regex, scores
 * reorder the fused list, and any failure (model down, no scores) keeps the RRF order.
 */
class SpringAiRerankFallbackTest {

    private static LlmRerankPostProcessor rerank(ScriptedChatModel model) {
        return new RagTestKit(mock(ContentEmbeddingRepository.class), mock(DocumentChunkRepository.class),
                new FakeEmbeddingModel(), model, new AiProperties()).rerank;
    }

    private static List<Document> docs(int n) {
        List<Document> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(Document.builder().id("chunk:" + i).text("doc " + i)
                    .metadata(Map.of(RagDocuments.CONTENT_TYPE, "SKILL", RagDocuments.CONTENT_ID, (long) i)).build());
        }
        return out;
    }

    private static List<String> ids(List<Document> docs) {
        return docs.stream().map(Document::getId).toList();
    }

    @Test
    void modelDown_keepsTheFusedOrder_cutToTopK() {
        List<Document> out = rerank(ScriptedChatModel.failing()).rerank(1L, "q", docs(5), 3, "ollama");

        assertThat(ids(out)).containsExactly("chunk:0", "chunk:1", "chunk:2");
    }

    @Test
    void garbageReply_keepsTheFusedOrder() {
        List<Document> out = rerank(ScriptedChatModel.replying("FAKE_OK_RESPONSE")).rerank(1L, "q", docs(3), 10, null);

        assertThat(ids(out)).containsExactly("chunk:0", "chunk:1", "chunk:2");
    }

    @Test
    void scoresReorder_withMainsPrompt() {
        ScriptedChatModel model = ScriptedChatModel.replying("[0]: 2\n[1]: 9\n[2]: 5");

        List<Document> out = rerank(model).rerank(1L, "Kafka?", docs(3), 2, null);

        assertThat(ids(out)).containsExactly("chunk:1", "chunk:2");
        var messages = model.prompts.get(0).getInstructions();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(messages.get(0).getText()).isEqualTo(LlmRerankPostProcessor.SYSTEM_PROMPT);
        assertThat(messages.get(1).getText()).isEqualTo("Rate the relevance of each document to the query on a scale of 0-10.\n"
                + "Query: Kafka?\n\n[0] doc 0\n\n[1] doc 1\n\n[2] doc 2\n\n"
                + "Respond with ONLY the scores in format: [index]: score\nExample: [0]: 8.5\n[1]: 3.2\n");
    }

    @Test
    void onlyTheFirstTenAreScored_theRestFollow() {
        ScriptedChatModel model = ScriptedChatModel.replying("[9]: 10");

        List<Document> out = rerank(model).rerank(1L, "q", docs(12), 12, null);

        assertThat(ids(out).get(0)).isEqualTo("chunk:9");
        assertThat(ids(out).subList(10, 12)).containsExactly("chunk:10", "chunk:11");
    }

    @Test
    void singleCandidate_noCall() {
        ScriptedChatModel model = ScriptedChatModel.replying("[0]: 1");

        assertThat(rerank(model).rerank(1L, "q", docs(1), 10, null)).hasSize(1);
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void asPostProcessor_readsTenantAndTopKFromTheQuery() {
        ScriptedChatModel model = ScriptedChatModel.failing();
        Query query = new Query("q", List.of(), Map.of(RagQueryContext.TENANT_ID, 1L));

        List<Document> out = rerank(model).process(query, docs(12));

        assertThat(out).hasSize(10);
    }
}
