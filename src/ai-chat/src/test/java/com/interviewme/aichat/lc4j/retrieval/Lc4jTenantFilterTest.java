package com.interviewme.aichat.lc4j.retrieval;

import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import com.interviewme.aichat.lc4j.rag.RagQueries;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.ce;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-028 — tenant isolation of the LangChain4j store adapters: the dynamic filter is the
 * expected metadata filter, a search without a tenant is refused, and the same filters isolate
 * tenants on the stock {@link InMemoryEmbeddingStore}. Synthetic tenants: Alpha = 1, Beta = 2, 7.
 */
class Lc4jTenantFilterTest {

    private static final Embedding Q = Embedding.from(FakeEmbeddingModel.vector("synthetic question"));

    @Test
    void candidateChatFilter_isTenantEqualsAndNotJobPosting() {
        Query query = RagQueries.query("Kafka pipelines", 7L);

        assertThat(TenantFilters.candidateChat().apply(query))
                .isEqualTo(metadataKey("tenant_id").isEqualTo(7L)
                        .and(metadataKey("content_type").isNotEqualTo("JOB_POSTING")));
    }

    @Test
    void typeFilter_isTenantEqualsAndTypeEquals() {
        assertThat(TenantFilters.ofType(ContentType.SKILL).apply(RagQueries.query("q", 7L)))
                .isEqualTo(metadataKey("tenant_id").isEqualTo(7L).and(metadataKey("content_type").isEqualTo("SKILL")));
    }

    @Test
    void queryWithoutTenant_isRefusedByTheDynamicFilter() {
        assertThatThrownBy(() -> TenantFilters.candidateChat().apply(Query.from("no tenant here")))
                .isInstanceOf(MissingTenantFilterException.class);
    }

    @Test
    void storeSearchWithoutTenant_throwsAndNeverQueries() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        ContentEmbeddingStore store = new ContentEmbeddingStore(repo);

        assertThatThrownBy(() -> store.search(EmbeddingSearchRequest.builder().queryEmbedding(Q).maxResults(5).build()))
                .isInstanceOf(MissingTenantFilterException.class);
        assertThatThrownBy(() -> store.search(EmbeddingSearchRequest.builder().queryEmbedding(Q).maxResults(5)
                .filter(metadataKey("content_type").isNotEqualTo("JOB_POSTING")).build()))
                .isInstanceOf(MissingTenantFilterException.class);
        verifyNoInteractions(repo);
    }

    @Test
    void chunkStoreSearchWithoutTenant_throws() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);

        assertThatThrownBy(() -> new DocumentChunkStore(repo).search(
                EmbeddingSearchRequest.builder().queryEmbedding(Q).maxResults(5).build()))
                .isInstanceOf(MissingTenantFilterException.class);
        verifyNoInteractions(repo);
    }

    @Test
    void lexicalRetrieverWithoutTenant_throws() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        Bm25ContentRetriever bm25 = new Bm25ContentRetriever(Bm25ContentRetriever.Lane.CHUNK, repo, q -> 5);

        assertThatThrownBy(() -> bm25.retrieve(Query.from("Kafka")))
                .isInstanceOf(MissingTenantFilterException.class);
        verifyNoInteractions(repo);
    }

    @Test
    void candidateChatFilter_dispatchesToTheExistingTenantQuery() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        when(repo.findTopKBySimilarity(eq(1L), anyString(), eq(5), eq(0.25)))
                .thenReturn(List.of(ce(10, 1, ContentType.SKILL, 101, "Candidate Alpha builds Kafka pipelines")));

        var result = new ContentEmbeddingStore(repo).search(EmbeddingSearchRequest.builder()
                .queryEmbedding(Q).maxResults(5).minScore(0.25).filter(TenantFilters.candidateChat(1L)).build());

        assertThat(result.matches()).hasSize(1);
        TextSegment s = result.matches().get(0).embedded();
        assertThat(result.matches().get(0).embeddingId()).isEqualTo("ce:1:SKILL:101");
        assertThat(s.metadata().getLong("tenant_id")).isEqualTo(1L);
        assertThat(s.metadata().getString("content_type")).isEqualTo("SKILL");
        verify(repo, never()).findTopKBySimilarityAndType(anyLong(), anyString(), anyString(), anyInt(), anyDouble());
    }

    @Test
    void isInFilter_queriesEachTypeAndMergesByScore() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        float[] q = FakeEmbeddingModel.vector("synthetic question");
        var skill = ce(1, 1, ContentType.SKILL, 11, "skill row");
        skill.setEmbedding(com.interviewme.aichat.service.EmbeddingService.floatArrayToString(FakeEmbeddingModel.vector("other")));
        var project = ce(2, 1, ContentType.PROJECT, 22, "project row");
        project.setEmbedding(com.interviewme.aichat.service.EmbeddingService.floatArrayToString(q)); // cosine 1.0
        when(repo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("SKILL"), anyInt(), anyDouble())).thenReturn(List.of(skill));
        when(repo.findTopKBySimilarityAndType(eq(1L), anyString(), eq("PROJECT"), anyInt(), anyDouble())).thenReturn(List.of(project));

        var result = new ContentEmbeddingStore(repo).search(EmbeddingSearchRequest.builder()
                .queryEmbedding(Embedding.from(q)).maxResults(5)
                .filter(metadataKey("tenant_id").isEqualTo(1L).and(metadataKey("content_type").isIn("SKILL", "PROJECT")))
                .build());

        assertThat(result.matches()).extracting(m -> m.embedded().text()).containsExactly("project row", "skill row");
    }

    @Test
    void unsupportedFilters_areRejected() {
        ContentEmbeddingStore store = new ContentEmbeddingStore(mock(ContentEmbeddingRepository.class));

        // tenant only, without the JOB_POSTING exclusion: there is no "all types" query for it
        assertThatThrownBy(() -> store.search(EmbeddingSearchRequest.builder().queryEmbedding(Q).maxResults(5)
                .filter(metadataKey("tenant_id").isEqualTo(1L)).build()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.search(EmbeddingSearchRequest.builder().queryEmbedding(Q).maxResults(5)
                .filter(metadataKey("tenant_id").isEqualTo(1L).or(metadataKey("tenant_id").isEqualTo(2L))).build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void stockInMemoryStore_isolatesTenantsWithTheSameFilters() {
        FakeEmbeddingModel model = new FakeEmbeddingModel();
        InMemoryEmbeddingStore<TextSegment> store = new InMemoryEmbeddingStore<>();
        add(store, model, "Candidate Alpha builds Kafka pipelines at acme-widgets", 1L, "SKILL");
        add(store, model, "Candidate Beta builds Kafka pipelines at beta-gadgets", 2L, "SKILL");
        add(store, model, "Kafka pipelines posting for acme-widgets", 1L, "JOB_POSTING");

        EmbeddingStoreContentRetriever retriever = EmbeddingStoreContentRetriever.builder()
                .embeddingStore(store)
                .embeddingModel(model)
                .maxResults(10)
                .minScore(0.0)
                .dynamicFilter(TenantFilters.candidateChat())
                .build();

        List<Content> alpha = retriever.retrieve(RagQueries.query("Kafka pipelines", 1L));
        List<Content> beta = retriever.retrieve(RagQueries.query("Kafka pipelines", 2L));

        assertThat(alpha).extracting(c -> c.textSegment().text())
                .containsExactly("Candidate Alpha builds Kafka pipelines at acme-widgets");
        assertThat(beta).extracting(c -> c.textSegment().text())
                .containsExactly("Candidate Beta builds Kafka pipelines at beta-gadgets");
    }

    private static void add(InMemoryEmbeddingStore<TextSegment> store, FakeEmbeddingModel model, String text,
                            long tenantId, String type) {
        Metadata m = new Metadata().put("tenant_id", tenantId).put("content_type", type);
        TextSegment s = TextSegment.from(text, m);
        store.add(model.embed(s).content(), s);
    }
}
