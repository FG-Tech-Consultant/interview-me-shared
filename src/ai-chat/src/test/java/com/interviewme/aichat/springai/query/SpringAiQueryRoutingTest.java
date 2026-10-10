package com.interviewme.aichat.springai.query;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import com.interviewme.aichat.springai.query.routing.ContentTypeRoutingDocumentRetriever;
import com.interviewme.aichat.springai.rag.RagTestKit;
import com.interviewme.aichat.springai.rag.RagTestKit.ScriptedChatModel;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-028 (C10) — LLM query routing with c40dbcf's semantics: a deterministic fake
 * picks SKILL + PROJECT (options 1 and 3), each type is embedded and searched on its own and
 * the lists are concatenated in reply order, the prompt is LangChain4j's router template
 * verbatim, and an unusable reply routes nowhere (LangChain4j {@code DO_NOT_ROUTE}).
 */
class SpringAiQueryRoutingTest {

    private static ContentEmbedding row(long id, ContentType type, String text) {
        ContentEmbedding ce = new ContentEmbedding();
        ce.setId(id);
        ce.setTenantId(1L);
        ce.setContentType(type);
        ce.setContentId(id * 10);
        ce.setContentText(text);
        return ce;
    }

    private static RagTestKit kit(ScriptedChatModel model, ContentEmbeddingRepository repo) {
        return new RagTestKit(repo, mock(DocumentChunkRepository.class), new FakeEmbeddingModel(), model,
                new AiProperties());
    }

    @Test
    void fakePicksSkillAndProject_andTheStoreSearchesOnlyThoseTypes() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        when(repo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("SKILL"), anyInt(), anyDouble()))
                .thenReturn(List.of(row(1, ContentType.SKILL, "Kafka streaming")));
        when(repo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("PROJECT"), anyInt(), anyDouble()))
                .thenReturn(List.of(row(2, ContentType.PROJECT, "widget ledger")));
        ScriptedChatModel model = ScriptedChatModel.replying("1, 3");
        ContentTypeRoutingDocumentRetriever routing = kit(model, repo).routing;

        List<Document> docs = routing.retrieve(new Query("Which Kafka projects?", List.of(),
                Map.of(RagQueryContext.TENANT_ID, 1L)));

        assertThat(docs).extracting(Document::getId).containsExactly("ce:1:SKILL:10", "ce:1:PROJECT:20");
        verify(repo, never()).findTopKBySimilarityAndType(anyLong(), anyString(), eq("JOB"), anyInt(), anyDouble());
        verify(repo, never()).findTopKBySimilarity(anyLong(), anyString(), anyInt(), anyDouble());

        var messages = model.prompts.get(0).getInstructions();
        assertThat(messages).extracting(m -> m.getMessageType()).containsExactly(MessageType.USER);
        assertThat(messages.get(0).getText()).isEqualTo("""
                Based on the user query, determine the most suitable data source(s) to retrieve relevant information from the following options:
                1: technical skills, programming languages, frameworks, tools, and technologies the candidate knows
                2: personal stories, case studies, challenges overcome, STAR format narratives
                3: software projects, applications built, technical implementations and architectures
                4: work experience, job history, companies, roles, responsibilities, employment dates
                5: education background, degrees, universities, certifications, courses, academic qualifications
                6: professional summary, career overview, headline, location
                7: languages spoken, language proficiency, fluency levels, native language, multilingual abilities
                It is very important that your answer consists of either a single number or multiple numbers separated by commas and nothing else!
                User query: Which Kafka projects?""");
    }

    @Test
    void routeOrder_followsTheReply() {
        ContentTypeRoutingDocumentRetriever routing = kit(ScriptedChatModel.replying("3,1"),
                mock(ContentEmbeddingRepository.class)).routing;

        assertThat(routing.route("q")).containsExactly(ContentType.PROJECT, ContentType.SKILL);
    }

    @Test
    void unparsableReplyOrFailedCall_routesNowhere() {
        assertThat(kit(ScriptedChatModel.replying("FAKE_OK_RESPONSE"), mock(ContentEmbeddingRepository.class))
                .routing.route("q")).isEmpty();
        assertThat(kit(ScriptedChatModel.failing(), mock(ContentEmbeddingRepository.class))
                .routing.route("q")).isEmpty();
        assertThat(kit(ScriptedChatModel.replying("FAKE_OK_RESPONSE"), mock(ContentEmbeddingRepository.class))
                .routing.retrieve(new Query("q", List.of(), Map.of(RagQueryContext.TENANT_ID, 1L)))).isEmpty();
    }

    @Test
    void outOfRangeOptionFailsTheRetrieval() {
        ContentTypeRoutingDocumentRetriever routing = kit(ScriptedChatModel.replying("1, 9"),
                mock(ContentEmbeddingRepository.class)).routing;

        assertThat(routing.route("q")).containsExactly(ContentType.SKILL, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                routing.retrieve(new Query("q", List.of(), Map.of(RagQueryContext.TENANT_ID, 1L))))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void routingIsOnlyOfferedWhenOllamaIsConfigured() {
        AiProperties props = new AiProperties();
        RagTestKit off = new RagTestKit(mock(ContentEmbeddingRepository.class), mock(DocumentChunkRepository.class),
                new FakeEmbeddingModel(), ScriptedChatModel.replying("1"), props);
        assertThat(off.routing.enabled()).isFalse();
        props.getOllama().setBaseUrl("http://ollama.invalid:11434");
        assertThat(off.routing.enabled()).isTrue();
    }
}
