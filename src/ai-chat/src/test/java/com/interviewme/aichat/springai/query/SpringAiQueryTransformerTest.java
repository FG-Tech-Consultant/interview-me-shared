package com.interviewme.aichat.springai.query;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import com.interviewme.aichat.springai.rag.RagTestKit;
import com.interviewme.aichat.springai.rag.RagTestKit.ScriptedChatModel;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.rag.Query;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spec 053 S-028 (C9) — multi-query expansion (stock {@code MultiQueryExpander} with main's
 * text) and the HyDE query transformer.
 */
class SpringAiQueryTransformerTest {

    private static RagTestKit kit(ScriptedChatModel model, EmbeddingModel embeddings) {
        AiProperties props = new AiProperties();
        props.getChat().setMaxTokens(800);
        return new RagTestKit(mock(ContentEmbeddingRepository.class), mock(DocumentChunkRepository.class),
                embeddings, model, props);
    }

    private static Query query(String text) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put(RagQueryContext.TENANT_ID, 1L);
        return new Query(text, List.of(), ctx);
    }

    @Test
    void multiQuery_keepsOriginalFirst_andStripsMainsNumbering() {
        ScriptedChatModel model = ScriptedChatModel.replying(
                "1. Kafka stream processing experience\n2) event pipelines built\n3: messaging platform work");

        List<Query> out = kit(model, new FakeEmbeddingModel()).expanders.multiQuery(1L).expand(query("Kafka pipelines"));

        assertThat(out).extracting(Query::text).containsExactly("Kafka pipelines",
                "Kafka stream processing experience", "event pipelines built", "messaging platform work");
        // Main's request: the instruction as the system message, "Query: q" as the user message.
        var messages = model.prompts.get(0).getInstructions();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.SYSTEM, MessageType.USER);
        assertThat(messages.get(0).getText()).isEqualTo(
                "You are a query expansion assistant. Given a user query, generate exactly 3 alternative "
                        + "versions of the query that capture different perspectives or aspects. "
                        + "Each version should help find relevant documents that the original query might miss. "
                        + "Output ONLY the queries, one per line, numbered 1-3. Do not include explanations.");
        assertThat(messages.get(1).getText()).isEqualTo("Query: Kafka pipelines");
    }

    @Test
    void multiQuery_failureReturnsTheOriginalOnly_andAnyLineCountIsKept() {
        Query q = query("Kafka pipelines");

        assertThat(kit(ScriptedChatModel.failing(), new FakeEmbeddingModel()).expanders.multiQuery(1L).expand(q))
                .containsExactly(q);
        // Main's parser: any number of lines, short ones (<= 5 chars) dropped, at most 3 kept.
        assertThat(kit(ScriptedChatModel.replying("only one variant line"), new FakeEmbeddingModel())
                .expanders.multiQuery(1L).expand(q)).extracting(Query::text)
                .containsExactly("Kafka pipelines", "only one variant line");
        assertThat(kit(ScriptedChatModel.replying("a\n\nfirst variant\n2. abc\nsecond variant\nthird variant\nfourth variant"),
                new FakeEmbeddingModel()).expanders.multiQuery(1L).expand(q)).extracting(Query::text)
                .containsExactly("Kafka pipelines", "first variant", "second variant", "third variant");
    }

    @Test
    void hyde_returnsAPassageQueryFlaggedHyde_withoutTouchingTheInput() {
        ScriptedChatModel model = ScriptedChatModel.replying("Candidate Alpha ran Kafka pipelines at acme-widgets.");
        RagTrace trace = new RagTrace();
        Query in = query("Did she use Kafka?");
        in.context().put(RagQueryContext.TRACE, trace);

        Query out = kit(model, new FakeEmbeddingModel()).hyde.transform(in);

        assertThat(out.text()).isEqualTo("Candidate Alpha ran Kafka pipelines at acme-widgets.");
        assertThat(RagQueryContext.hyde(out)).isTrue();
        assertThat(RagQueryContext.hyde(in)).isFalse();
        assertThat(model.prompts.get(0).getInstructions().get(0).getText()).isEqualTo(HydeQueryTransformer.SYSTEM_PROMPT);
        assertThat(model.prompts.get(0).getInstructions().get(1).getText()).isEqualTo("Did she use Kafka?");
        assertThat(trace.toDto(false).hydeUsed()).isTrue();
    }

    @Test
    void hyde_failureBlankOrNoEmbeddingModel_returnsTheInput() {
        Query in = query("Did she use Kafka?");

        assertThat(kit(ScriptedChatModel.failing(), new FakeEmbeddingModel()).hyde.transform(in)).isSameAs(in);
        assertThat(kit(ScriptedChatModel.replying("  "), new FakeEmbeddingModel()).hyde.transform(in)).isSameAs(in);

        ScriptedChatModel unused = ScriptedChatModel.replying("passage");
        assertThat(kit(unused, null).hyde.transform(in)).isSameAs(in);
        assertThat(unused.prompts).isEmpty();
    }
}
