package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.List;
import java.util.Map;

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
 * Spec 053 S-028 (C7) — the mandatory tenant filter: the portable expressions, their
 * translation onto main's native repository queries, and stock Spring AI filtering on a
 * {@link SimpleVectorStore} with two synthetic tenants.
 */
class SpringAiTenantFilterTest {

    private final FilterExpressionBuilder b = new FilterExpressionBuilder();

    @Test
    void candidateChatExpression_isTenantAndNotJobPosting() {
        assertThat(TenantFilterExpressions.candidateChat(7L))
                .isEqualTo(b.and(b.eq("tenant_id", 7L), b.ne("content_type", "JOB_POSTING")).build());
    }

    @Test
    void ofTypeAndOfTypesExpressions() {
        assertThat(TenantFilterExpressions.ofType(7L, ContentType.SKILL))
                .isEqualTo(b.and(b.eq("tenant_id", 7L), b.eq("content_type", "SKILL")).build());
        assertThat(TenantFilterExpressions.ofTypes(7L, List.of(ContentType.SKILL, ContentType.PROJECT)))
                .isEqualTo(b.and(b.eq("tenant_id", 7L), b.in("content_type", List.of("SKILL", "PROJECT"))).build());
    }

    @Test
    void translator_reducesTheGrammar() {
        FilterExpressionTranslator.Scope chat = FilterExpressionTranslator.translate(TenantFilterExpressions.candidateChat(7L));
        assertThat(chat.tenantId()).isEqualTo(7L);
        assertThat(chat.typeRestricted()).isFalse();

        FilterExpressionTranslator.Scope in = FilterExpressionTranslator.translate(
                TenantFilterExpressions.ofTypes(7L, List.of(ContentType.SKILL, ContentType.PROJECT)));
        assertThat(in.includeTypes()).containsExactly(ContentType.SKILL, ContentType.PROJECT);

        assertThatThrownBy(() -> FilterExpressionTranslator.translate(
                b.or(b.eq("tenant_id", 7L), b.eq("tenant_id", 8L)).build()))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> FilterExpressionTranslator.translate(
                b.and(b.eq("tenant_id", 7L), b.ne("content_type", "SKILL")).build()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void storesThrowWithoutATenant() {
        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        DocumentChunkRepository chunkRepo = mock(DocumentChunkRepository.class);
        QueryEmbedder embedder = new QueryEmbedder(new FakeEmbeddingModel());
        ContentEmbeddingVectorStore ceStore = new ContentEmbeddingVectorStore(ceRepo, embedder);
        DocumentChunkVectorStore chunkStore = new DocumentChunkVectorStore(chunkRepo, embedder);

        SearchRequest noFilter = SearchRequest.builder().query("Kafka").build();
        SearchRequest typeOnly = SearchRequest.builder().query("Kafka")
                .filterExpression(b.ne("content_type", "JOB_POSTING").build()).build();

        assertThatThrownBy(() -> ceStore.similaritySearch(noFilter)).isInstanceOf(MissingTenantFilterException.class);
        assertThatThrownBy(() -> ceStore.similaritySearch(typeOnly)).isInstanceOf(MissingTenantFilterException.class);
        assertThatThrownBy(() -> chunkStore.similaritySearch(noFilter)).isInstanceOf(MissingTenantFilterException.class);
        assertThatThrownBy(() -> new VectorStoreDocumentRetriever(ceStore, null, null, null).retrieve(new Query("Kafka")))
                .isInstanceOf(MissingTenantFilterException.class);
        assertThatThrownBy(() -> new Bm25DocumentRetriever(Bm25DocumentRetriever.Lane.CHUNK, chunkRepo, 10)
                .retrieve(new Query("Kafka"))).isInstanceOf(MissingTenantFilterException.class);
        verifyNoInteractions(ceRepo, chunkRepo);
    }

    @Test
    void candidateChatFilter_dispatchesToTheTenantScopedQuery_withTheQueryPrefix() {
        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        when(ceRepo.findTopKBySimilarity(anyLong(), anyString(), anyInt(), anyDouble())).thenReturn(List.of());
        ContentEmbeddingVectorStore store = new ContentEmbeddingVectorStore(ceRepo, new QueryEmbedder(new FakeEmbeddingModel()));

        Map<String, Object> ctx = Map.of(VectorStoreDocumentRetriever.FILTER_EXPRESSION, TenantFilterExpressions.candidateChat(7L));
        VectorStoreDocumentRetriever.builder().vectorStore(store).topK(5).similarityThreshold(0.25).build()
                .retrieve(new Query("Kafka", List.of(), ctx));

        String expected = EmbeddingService.floatArrayToString(FakeEmbeddingModel.vector("search_query: Kafka"));
        verify(ceRepo).findTopKBySimilarity(7L, expected, 5, 0.25);
        verify(ceRepo, never()).findTopKBySimilarityAndType(anyLong(), anyString(), anyString(), anyInt(), anyDouble());
    }

    @Test
    void inFilter_loopsPerTypeAndMergesByScore() {
        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        float[] q = FakeEmbeddingModel.vector("search_query: Kafka");
        ContentEmbedding skill = row(1, 7, ContentType.SKILL, 10, "skill text", FakeEmbeddingModel.vector("other"));
        ContentEmbedding project = row(2, 7, ContentType.PROJECT, 20, "project text", q); // identical → cosine 1
        when(ceRepo.findTopKBySimilarityAndType(eq(7L), anyString(), eq("SKILL"), anyInt(), anyDouble()))
                .thenReturn(List.of(skill));
        when(ceRepo.findTopKBySimilarityAndType(eq(7L), anyString(), eq("PROJECT"), anyInt(), anyDouble()))
                .thenReturn(List.of(project));
        ContentEmbeddingVectorStore store = new ContentEmbeddingVectorStore(ceRepo, new QueryEmbedder(new FakeEmbeddingModel()));

        List<Document> docs = store.similaritySearch(SearchRequest.builder().query("Kafka").topK(10)
                .filterExpression(TenantFilterExpressions.ofTypes(7L, List.of(ContentType.SKILL, ContentType.PROJECT)))
                .build());

        assertThat(docs).extracting(Document::getId).containsExactly("ce:7:PROJECT:20", "ce:7:SKILL:10");
        verify(ceRepo, never()).findTopKBySimilarity(anyLong(), anyString(), anyInt(), anyDouble());
    }

    @Test
    void twoTenants_onTheStockSimpleVectorStore() {
        // Identical texts: every document is a perfect match for the query, so only the
        // filter (tenant, JOB_POSTING exclusion) decides what comes back.
        SimpleVectorStore store = SimpleVectorStore.builder(new FakeEmbeddingModel()).build();
        store.add(List.of(
                doc("a-skill", 1L, "SKILL", "Kafka pipelines"),
                doc("a-posting", 1L, "JOB_POSTING", "Kafka pipelines"),
                doc("b-skill", 2L, "SKILL", "Kafka pipelines")));

        List<Document> alpha = store.similaritySearch(SearchRequest.builder().query("Kafka pipelines").topK(10)
                .similarityThresholdAll().filterExpression(TenantFilterExpressions.candidateChat(1L)).build());
        List<Document> beta = store.similaritySearch(SearchRequest.builder().query("Kafka pipelines").topK(10)
                .similarityThresholdAll().filterExpression(TenantFilterExpressions.candidateChat(2L)).build());

        assertThat(alpha).extracting(Document::getId).containsExactly("a-skill");
        assertThat(beta).extracting(Document::getId).containsExactly("b-skill");
    }

    private static Document doc(String id, long tenant, String type, String text) {
        return Document.builder().id(id).text(text)
                .metadata(Map.of(RagDocuments.TENANT_ID, tenant, RagDocuments.CONTENT_TYPE, type)).build();
    }

    private static ContentEmbedding row(long id, long tenant, ContentType type, long contentId, String text, float[] v) {
        ContentEmbedding ce = new ContentEmbedding();
        ce.setId(id);
        ce.setTenantId(tenant);
        ce.setContentType(type);
        ce.setContentId(contentId);
        ce.setContentText(text);
        ce.setEmbedding(EmbeddingService.floatArrayToString(v));
        return ce;
    }
}
