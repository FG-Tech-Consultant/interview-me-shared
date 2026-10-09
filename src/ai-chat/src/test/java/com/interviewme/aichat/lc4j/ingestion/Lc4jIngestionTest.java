package com.interviewme.aichat.lc4j.ingestion;

import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.ChunkingService;
import com.interviewme.aichat.service.EmbeddingService;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-028 — ingestion through LangChain4j's {@code EmbeddingStoreIngestor}: the DOCUMENT
 * prefix reaches the embedding model, the native upsert / insert receive main's arguments, the
 * metadata keys and deterministic ids are set, and parent-child boundaries are main's.
 */
class Lc4jIngestionTest {

    @Test
    void contentIngestion_prefixesTheTextAndUpsertsWithTheDeterministicId() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        FakeEmbeddingModel model = new FakeEmbeddingModel();
        ContentEmbeddingStore store = new ContentEmbeddingStore(repo);
        EmbeddingService service = new EmbeddingService(
                new ContentIngestor(store, new DocumentChunkStore(mock(DocumentChunkRepository.class)), model), store);

        service.generateEmbedding(1L, ContentType.SKILL, 101L, "Candidate Alpha builds Kafka pipelines");

        assertThat(model.seenTexts()).containsExactly("search_document: Candidate Alpha builds Kafka pipelines");
        verify(repo).upsertEmbedding(1L, "SKILL", 101L, "Candidate Alpha builds Kafka pipelines",
                EmbeddingService.floatArrayToString(FakeEmbeddingModel.vector("search_document: Candidate Alpha builds Kafka pipelines")));
    }

    @Test
    void transformer_setsTheMetadataKeysAndId() {
        var doc = TenantMetadataTransformer.forContentEmbedding()
                .transform(TenantMetadataTransformer.document(2L, "JOB", 202L, "Candidate Beta led a team"));

        Metadata m = doc.metadata();
        assertThat(m.getLong("tenant_id")).isEqualTo(2L);
        assertThat(m.getString("content_type")).isEqualTo("JOB");
        assertThat(m.getLong("content_id")).isEqualTo(202L);
        assertThat(m.getString("source")).isEqualTo("content_embedding");
        assertThat(m.getString("id")).isEqualTo("ce:2:JOB:202");
    }

    @Test
    void storeAddAll_returnsDeterministicIds() {
        ContentEmbeddingStore store = new ContentEmbeddingStore(mock(ContentEmbeddingRepository.class));
        TextSegment s = TextSegment.from("Candidate Alpha", RagSegments.contentEmbeddingMetadata(1L, "SKILL", 7L));

        assertThat(store.addAll(List.of(Embedding.from(new float[]{0.1f})), List.of(s))).containsExactly("ce:1:SKILL:7");
    }

    @Test
    void withoutAnEmbeddingModel_contentIngestionIsSkipped() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        ContentEmbeddingStore store = new ContentEmbeddingStore(repo);
        EmbeddingService service = new EmbeddingService(
                new ContentIngestor(store, new DocumentChunkStore(mock(DocumentChunkRepository.class)), (EmbeddingModel) null), store);

        service.generateEmbedding(1L, ContentType.SKILL, 101L, "text");

        verifyNoInteractions(repo);
    }

    @Test
    void deleteEmbedding_removesTheRowByItsKey() {
        ContentEmbeddingRepository repo = mock(ContentEmbeddingRepository.class);
        ContentEmbeddingStore store = new ContentEmbeddingStore(repo);
        EmbeddingService service = new EmbeddingService(
                new ContentIngestor(store, new DocumentChunkStore(mock(DocumentChunkRepository.class)), new FakeEmbeddingModel()), store);

        service.deleteEmbedding(1L, ContentType.PROJECT, 30L);

        verify(repo).deleteByTenantIdAndContentTypeAndContentId(1L, ContentType.PROJECT, 30L);
    }

    @Test
    void shortContent_isOneChunkWithoutParent_embeddedWithTheDocumentPrefix() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        DocumentChunk stored = new DocumentChunk();
        stored.setId(55L);
        stored.setChunkIndex(0);
        when(repo.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(1L, ContentType.STORY, 40L))
                .thenReturn(List.of(stored));
        FakeEmbeddingModel model = new FakeEmbeddingModel();
        ChunkingService chunking = chunking(repo, model);

        chunking.chunkAndStore(1L, ContentType.STORY, 40L, "An incident story of Candidate Alpha.");

        verify(repo).deleteByTenantIdAndContentTypeAndContentId(1L, "STORY", 40L);
        verify(repo).insertChunk(eq(1L), eq("STORY"), eq(40L), isNull(), eq(0),
                eq("An incident story of Candidate Alpha."), anyString());
        assertThat(model.seenTexts()).containsExactly("search_document: An incident story of Candidate Alpha.");
    }

    @Test
    void longContent_parentsWithoutEmbeddingAndChildrenWithMainBoundaries() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        List<DocumentChunk> rows = new ArrayList<>();
        // the "database": every insert becomes a row with a fresh id
        org.mockito.Mockito.doAnswer(inv -> {
            DocumentChunk c = new DocumentChunk();
            c.setId(100L + rows.size());
            c.setParentChunkId(inv.getArgument(3));
            c.setChunkIndex(inv.getArgument(4));
            c.setChunkText(inv.getArgument(5));
            c.setEmbedding(inv.getArgument(6));
            rows.add(c);
            return null;
        }).when(repo).insertChunk(anyLong(), anyString(), anyLong(), nullable(Long.class), anyInt(), anyString(), nullable(String.class));
        when(repo.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(anyLong(), any(), anyLong()))
                .thenAnswer(inv -> List.copyOf(rows));
        String content = "Candidate Alpha shipped the acme-widgets ledger. ".repeat(90); // ~4500 chars

        chunking(repo, new FakeEmbeddingModel()).chunkAndStore(1L, ContentType.PROJECT, 30L, content);

        List<String> parents = ChunkingService.splitText(content, 2000, 100);
        List<DocumentChunk> parentRows = rows.stream().filter(r -> r.getParentChunkId() == null).toList();
        List<DocumentChunk> childRows = rows.stream().filter(r -> r.getParentChunkId() != null).toList();
        assertThat(parentRows).extracting(DocumentChunk::getChunkText).containsExactlyElementsOf(parents);
        assertThat(parentRows).allSatisfy(p -> assertThat(p.getEmbedding()).isNull());
        int expectedChildren = parents.stream().mapToInt(p -> ChunkingService.splitText(p, 500, 50).size()).sum();
        assertThat(childRows).hasSize(expectedChildren);
        assertThat(childRows).allSatisfy(c -> assertThat(c.getEmbedding()).startsWith("["));
        assertThat(childRows).extracting(DocumentChunk::getChunkIndex)
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, expectedChildren).boxed().toList());
        assertThat(childRows.get(0).getParentChunkId()).isEqualTo(parentRows.get(0).getId());
    }

    @Test
    void failedEmbedding_stillStoresTheChunkWithoutVector() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        EmbeddingModel failing = new EmbeddingModel() {
            @Override
            public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
                throw new IllegalStateException("embedding down (synthetic)");
            }
        };

        chunking(repo, failing).chunkAndStore(1L, ContentType.SKILL, 10L, "Kafka");

        verify(repo).insertChunk(eq(1L), eq("SKILL"), eq(10L), isNull(), eq(0), eq("Kafka"), isNull());
    }

    @Test
    void blankContent_onlyDeletes() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);

        chunking(repo, new FakeEmbeddingModel()).chunkAndStore(1L, ContentType.SKILL, 10L, "  ");

        verify(repo).deleteByTenantIdAndContentTypeAndContentId(1L, "SKILL", 10L);
        verify(repo, never()).insertChunk(anyLong(), anyString(), anyLong(), any(), anyInt(), anyString(), any());
    }

    @Test
    void chunkStoreAddAll_returnsChunkIds() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        DocumentChunk row = new DocumentChunk();
        row.setId(77L);
        row.setChunkIndex(3);
        row.setParentChunkId(70L);
        when(repo.findByTenantIdAndContentTypeAndContentIdOrderByChunkIndex(1L, ContentType.SKILL, 10L)).thenReturn(List.of(row));
        Metadata m = RagSegments.contentEmbeddingMetadata(1L, "SKILL", 10L).put("parent_chunk_id", 70L).put("chunk_index", 3);

        List<String> ids = new DocumentChunkStore(repo).addAll(List.of(Embedding.from(new float[]{1f})),
                List.of(TextSegment.from("child", m)));

        assertThat(ids).containsExactly("chunk:77");
        verify(repo, times(1)).insertChunk(1L, "SKILL", 10L, 70L, 3, "child", "[1.0]");
    }

    private static ChunkingService chunking(DocumentChunkRepository repo, EmbeddingModel model) {
        DocumentChunkStore store = new DocumentChunkStore(repo);
        return new ChunkingService(store,
                new ContentIngestor(new ContentEmbeddingStore(mock(ContentEmbeddingRepository.class)), store, model));
    }
}
