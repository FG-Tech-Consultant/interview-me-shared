package com.interviewme.aichat.lc4j.query;

import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouter;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouterConfig;
import com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.RecordingChatModel;
import com.interviewme.aichat.lc4j.rag.RagQueries;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;

import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.ce;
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
 * Spec 053 L-028 — the stock {@code LanguageModelQueryRouter} over the 7 per-type retrievers: a
 * deterministic fake picks SKILL + PROJECT, only those types are searched, for the query's tenant;
 * an unusable routing answer retrieves nothing (DO_NOT_ROUTE, as before 053).
 */
class Lc4jQueryRoutingTest {

    @Test
    void deterministicFakePicksSkillAndProject() {
        // Each routed retriever renders "--- TYPE ---\n<text>" (the pre-053 ProfileContentRetriever).
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        when(repo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("SKILL"), anyInt(), anyDouble()))
                .thenReturn(List.of(ce(1, 1, ContentType.SKILL, 11, "Kafka, Java")));
        when(repo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("PROJECT"), anyInt(), anyDouble()))
                .thenReturn(List.of(ce(2, 1, ContentType.PROJECT, 22, "acme-widgets ledger")));
        // options are numbered in declaration order: 1 SKILL, 2 STORY, 3 PROJECT, ...
        RecordingChatModel model = RecordingChatModel.answering("1, 3");
        ProfileQueryRouter router = ProfileQueryRouterConfig.build(model, repo,
                new FakeEmbeddingModel(), 5, 0.25);
        Query query = RagQueries.query("Which Kafka projects did Candidate Alpha build?", 1L);

        Collection<ContentRetriever> routed = router.router().route(query);

        assertThat(routed).extracting(r -> router.typeByRetriever().get(r))
                .containsExactly(ContentType.SKILL, ContentType.PROJECT);
        List<String> texts = routed.stream().flatMap(r -> r.retrieve(query).stream())
                .map(c -> c.textSegment().text()).toList();
        assertThat(texts).containsExactly("--- SKILL ---\nKafka, Java", "--- PROJECT ---\nacme-widgets ledger");
        verify(repo, never()).findTopKBySimilarityAndType(anyLong(), anyString(), eq("STORY"), anyInt(), anyDouble());
        assertThat(RecordingChatModel.user(model.requests.get(0)))
                .contains("1: technical skills").contains("3: software projects")
                .contains("Which Kafka projects did Candidate Alpha build?");
    }

    @Test
    void unusableAnswer_routesNowhere_asBefore053() {
        // LanguageModelQueryRouter's default DO_NOT_ROUTE, as c40dbcf's QueryRoutingConfig.
        ProfileQueryRouter router = ProfileQueryRouterConfig.build(RecordingChatModel.failing(),
                mock(ContentEmbeddingRepository.class), new FakeEmbeddingModel(), 5, 0.25);

        assertThat(router.router().route(RagQueries.query("anything", 1L))).isEmpty();
    }
}
