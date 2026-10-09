package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.RetrievedDocument;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-028 (C8) — the custom RRF {@code DocumentJoiner} on a synthetic lane fixture:
 * k=60 scores, first-seen (lane order) tie-break, fused top-K cut, untagged lists appended,
 * and the parent expansion + source dedup post-processor.
 */
class SpringAiRrfJoinerTest {

    private static Document hit(String id, String type, long contentId, String lane, int rank) {
        Map<String, Object> md = new HashMap<>();
        md.put(RagDocuments.CONTENT_TYPE, type);
        md.put(RagDocuments.CONTENT_ID, contentId);
        md.put(RagDocuments.LANE, lane);
        md.put(RagDocuments.LANE_RANK, rank);
        return Document.builder().id(id).text(id + " text").metadata(md).build();
    }

    private static Query query(int fusedK) {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put(RagQueryContext.TENANT_ID, 1L);
        ctx.put(RagQueryContext.FUSED_K, fusedK);
        return new Query("anything", List.of(), ctx);
    }

    /** lexical: c1 c2 | lexical content: e1 | vector: c2 c4 | vector content: e1 e2 */
    private static List<Document> lanes() {
        return List.of(
                hit("chunk:1", "SKILL", 10, RagDocuments.LANE_LEXICAL, 1),
                hit("chunk:2", "JOB", 20, RagDocuments.LANE_LEXICAL, 2),
                hit("ce:1:STORY:40", "STORY", 40, RagDocuments.LANE_LEXICAL, 1),
                hit("chunk:2", "JOB", 20, RagDocuments.LANE_VECTOR, 1),
                hit("chunk:4", "EDUCATION", 50, RagDocuments.LANE_VECTOR, 2),
                hit("ce:1:STORY:40", "STORY", 40, RagDocuments.LANE_VECTOR, 1),
                hit("ce:1:LANGUAGE:60", "LANGUAGE", 60, RagDocuments.LANE_VECTOR, 2));
    }

    @Test
    void fusesWithK60_andBreaksTiesByFirstSeenLaneOrder() {
        List<Document> fused = RrfDocumentJoiner.fuse(lanes());

        // e1: 1/61+1/61 ; c2: 1/62+1/61 ; c1: 1/61 ; c4: 1/62 (tie with e2, chunk lane seen first) ; e2: 1/62
        assertThat(fused).extracting(Document::getId).containsExactly(
                "ce:1:STORY:40", "chunk:2", "chunk:1", "chunk:4", "ce:1:LANGUAGE:60");
        assertThat(fused.get(0).getScore()).isEqualTo(2.0 / 61);
        assertThat(fused.get(1).getMetadata()).containsEntry(RagDocuments.BM25_RANK, 2)
                .containsEntry(RagDocuments.VECTOR_RANK, 1).doesNotContainKey(RagDocuments.LANE);

        RetrievedDocument traced = RagDocuments.toRetrieved(fused.get(1));
        assertThat(traced.getBm25Rank()).isEqualTo(2);
        assertThat(traced.getVectorRank()).isEqualTo(1);
        assertThat(traced.getRrfScore()).isEqualTo(1.0 / 62 + 1.0 / 61);
    }

    @Test
    void joinCutsEachQueryToItsFusedK_andAppendsUntaggedLists() {
        Map<Query, List<List<Document>>> perQuery = new LinkedHashMap<>();
        perQuery.put(query(2), List.of(lanes()));
        Document hyde = Document.builder().id("ce:1:PROJECT:70").text("hyde hit")
                .metadata(Map.of(RagDocuments.CONTENT_TYPE, "PROJECT", RagDocuments.CONTENT_ID, 70L)).build();
        Query hydeQuery = new Query("passage", List.of(), Map.of(RagQueryContext.HYDE, true));
        perQuery.put(hydeQuery, List.of(List.of(hyde)));

        List<Document> joined = new RrfDocumentJoiner(10).join(perQuery);

        assertThat(joined).extracting(Document::getId).containsExactly("ce:1:STORY:40", "chunk:2", "ce:1:PROJECT:70");
    }

    @Test
    void parentExpansion_setsParentText_andDedupsBySource() {
        DocumentChunkRepository repo = mock(DocumentChunkRepository.class);
        DocumentChunk parent = new DocumentChunk();
        parent.setId(9L);
        parent.setChunkText("full parent text");
        when(repo.findById(9L)).thenReturn(Optional.of(parent));
        ParentExpansionPostProcessor post = new ParentExpansionPostProcessor(
                new DocumentChunkVectorStore(repo, new QueryEmbedder(null)));

        Map<String, Object> childMd = new HashMap<>(Map.of(RagDocuments.CONTENT_TYPE, "EDUCATION",
                RagDocuments.CONTENT_ID, 50L, RagDocuments.PARENT_CHUNK_ID, 9L));
        Document child = Document.builder().id("chunk:4").text("child slice").metadata(childMd).build();
        Document sameSource = Document.builder().id("ce:1:EDUCATION:50").text("whole row")
                .metadata(Map.of(RagDocuments.CONTENT_TYPE, "EDUCATION", RagDocuments.CONTENT_ID, 50L)).build();

        List<Document> out = post.process(query(10), new ArrayList<>(List.of(child, sameSource)));

        assertThat(out).hasSize(1);
        assertThat(out.get(0).getText()).isEqualTo("child slice");
        assertThat(RagDocuments.contextText(out.get(0))).isEqualTo("full parent text");
    }
}
