package com.interviewme.aichat.springai.ingestion;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.ChunkingService;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.DocumentChunkVectorStore;
import com.interviewme.aichat.springai.retrieval.QueryEmbedder;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-028 (C6) — ingestion through the ETL pipeline: the document prefix reaches the
 * embedding model, the tenant metadata and ids are set, parents are stored without an
 * embedding, children point at their parent, and an embedding failure stores the chunk
 * without a vector (main's rule).
 */
class SpringAiIngestionTest {

    /** Records every text it embeds; delegates to the deterministic fake. */
    static final class RecordingEmbeddingModel implements EmbeddingModel {
        final List<String> inputs = new ArrayList<>();
        boolean fail;
        private final FakeEmbeddingModel fake = new FakeEmbeddingModel();

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            if (fail) throw new IllegalStateException("embedding provider down");
            inputs.addAll(request.getInstructions());
            return fake.call(request);
        }

        @Override
        public float[] embed(Document document) {
            return embed(document.getText());
        }
    }

    @Test
    void generateEmbedding_upsertsTheDocumentPrefixedVector() {
        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        RecordingEmbeddingModel model = new RecordingEmbeddingModel();
        QueryEmbedder embedder = new QueryEmbedder(model);
        ContentEmbeddingVectorStore store = new ContentEmbeddingVectorStore(ceRepo, embedder);
        EmbeddingService service = new EmbeddingService(
                new ContentEtlPipeline(store, new DocumentChunkVectorStore(mock(DocumentChunkRepository.class), embedder)),
                store);

        service.generateEmbedding(1L, ContentType.SKILL, 101L, "Kafka streaming pipelines");

        assertThat(model.inputs).containsExactly("search_document: Kafka streaming pipelines");
        verify(ceRepo).upsertEmbedding(1L, "SKILL", 101L, "Kafka streaming pipelines",
                EmbeddingService.floatArrayToString(FakeEmbeddingModel.vector("search_document: Kafka streaming pipelines")));

        service.deleteEmbedding(1L, ContentType.SKILL, 101L);
        verify(ceRepo).deleteByTenantIdAndContentTypeAndContentId(1L, ContentType.SKILL, 101L);
    }

    @Test
    void generateEmbedding_withoutAModel_isSkipped() {
        ContentEmbeddingRepository ceRepo = mock(ContentEmbeddingRepository.class);
        QueryEmbedder none = new QueryEmbedder(null);
        ContentEmbeddingVectorStore store = new ContentEmbeddingVectorStore(ceRepo, none);
        new EmbeddingService(new ContentEtlPipeline(store,
                new DocumentChunkVectorStore(mock(DocumentChunkRepository.class), none)), store)
                .generateEmbedding(1L, ContentType.SKILL, 101L, "text");

        verify(ceRepo, never()).upsertEmbedding(anyLong(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void enricher_setsTenantMetadataAndIds() {
        List<Document> chunks = new ParentChildTextSplitter()
                .andThen(new TenantMetadataEnricher(1L, ContentType.JOB, 102L))
                .apply(List.of(new Document("Candidate Alpha led the platform team.")));
        List<Document> unit = new TenantMetadataEnricher(1L, ContentType.JOB, 102L)
                .apply(List.of(new Document("Candidate Alpha led the platform team.")));

        assertThat(unit.get(0).getId()).isEqualTo("ce:1:JOB:102");
        assertThat(unit.get(0).getMetadata()).containsEntry(RagDocuments.TENANT_ID, 1L)
                .containsEntry(RagDocuments.CONTENT_TYPE, "JOB").containsEntry(RagDocuments.CONTENT_ID, 102L)
                .containsEntry(RagDocuments.SOURCE, "content_embedding");
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getId()).isEqualTo("chunk:1:JOB:102:0");
        assertThat(chunks.get(0).getMetadata()).containsEntry(RagDocuments.CHUNK_INDEX, 0)
                .containsEntry(RagDocuments.SOURCE, "document_chunk")
                .containsEntry(ParentChildTextSplitter.CHUNK_ROLE, ParentChildTextSplitter.ROLE_SINGLE);
    }

    @Test
    void chunkAndStore_longContent_parentsWithoutEmbedding_childrenLinked() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        DocumentChunk storedParent = new DocumentChunk();
        storedParent.setId(77L);
        storedParent.setChunkIndex(0);
        when(repo.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(1L, ContentType.STORY, 40L))
                .thenReturn(List.of(storedParent));
        RecordingEmbeddingModel model = new RecordingEmbeddingModel();
        QueryEmbedder embedder = new QueryEmbedder(model);
        DocumentChunkVectorStore chunkStore = new DocumentChunkVectorStore(repo, embedder);
        ChunkingService service = new ChunkingService(chunkStore,
                new ContentEtlPipeline(new ContentEmbeddingVectorStore(mock(ContentEmbeddingRepository.class), embedder),
                        chunkStore));

        String sentence = "Candidate Alpha shipped a synthetic widget ledger for acme-widgets. ";
        String content = sentence.repeat(30); // > 2000 chars → parent/child split
        service.chunkAndStore(1L, ContentType.STORY, 40L, content);

        List<String> parents = ChunkingService.splitText(content, 2000, 100);
        List<String> firstChildren = ChunkingService.splitText(parents.get(0), 500, 50);
        InOrder order = inOrder(repo);
        order.verify(repo).deleteByTenantIdAndContentTypeAndContentId(1L, "STORY", 40L);
        order.verify(repo).insertChunk(1L, "STORY", 40L, null, 0, parents.get(0), null);
        order.verify(repo).insertChunk(eq(1L), eq("STORY"), eq(40L), eq(77L), eq(0), eq(firstChildren.get(0)),
                eq(EmbeddingService.floatArrayToString(FakeEmbeddingModel.vector("search_document: " + firstChildren.get(0)))));
        assertThat(model.inputs).allMatch(s -> s.startsWith("search_document: "));
        assertThat(model.inputs).doesNotContain("search_document: " + parents.get(0));
    }

    @Test
    void chunkAndStore_embeddingFailure_storesTheChunkWithoutAVector() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        RecordingEmbeddingModel model = new RecordingEmbeddingModel();
        model.fail = true;
        QueryEmbedder embedder = new QueryEmbedder(model);
        DocumentChunkVectorStore chunkStore = new DocumentChunkVectorStore(repo, embedder);
        ChunkingService service = new ChunkingService(chunkStore,
                new ContentEtlPipeline(new ContentEmbeddingVectorStore(mock(ContentEmbeddingRepository.class), embedder),
                        chunkStore));

        service.chunkAndStore(1L, ContentType.SKILL, 10L, "Kafka");

        verify(repo).insertChunk(eq(1L), eq("SKILL"), eq(10L), isNull(), eq(0), eq("Kafka"), isNull());
    }

    @Test
    void chunkAndStore_blankContent_onlyDeletes() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        QueryEmbedder embedder = new QueryEmbedder(new FakeEmbeddingModel());
        DocumentChunkVectorStore chunkStore = new DocumentChunkVectorStore(repo, embedder);
        ChunkingService service = new ChunkingService(chunkStore,
                new ContentEtlPipeline(new ContentEmbeddingVectorStore(mock(ContentEmbeddingRepository.class), embedder),
                        chunkStore));

        service.chunkAndStore(1L, ContentType.SKILL, 10L, "  ");
        service.deleteChunks(1L, ContentType.SKILL, 11L);

        verify(repo).deleteByTenantIdAndContentTypeAndContentId(1L, "SKILL", 10L);
        verify(repo).deleteByTenantIdAndContentTypeAndContentId(1L, "SKILL", 11L);
        verify(repo, times(0)).insertChunk(anyLong(), anyString(), anyLong(), any(), anyInt(), anyString(), any());
    }
}
