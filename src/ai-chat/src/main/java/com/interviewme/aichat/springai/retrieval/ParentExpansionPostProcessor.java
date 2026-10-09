package com.interviewme.aichat.springai.retrieval;

import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-022 (C8) — parent-child expansion plus source dedup, as a
 * {@link DocumentPostProcessor}.
 *
 * <ol>
 *   <li>A child chunk that has a {@code parent_chunk_id} gets its parent's text as
 *       {@link RagDocuments#PARENT_TEXT}; the context block then shows the broader parent text
 *       while re-ranking and graph enrichment still read the child slice (main's
 *       {@code getContextText()} / {@code getText()} split).</li>
 *   <li>Rows of the same source document ({@code TYPE:contentId}: a content row and its chunk
 *       slices) collapse to the first occurrence (Spec 043 dedup).</li>
 * </ol>
 */
public class ParentExpansionPostProcessor implements DocumentPostProcessor {

    private final DocumentChunkVectorStore chunkStore;

    public ParentExpansionPostProcessor(DocumentChunkVectorStore chunkStore) {
        this.chunkStore = chunkStore;
    }

    @Override
    public List<Document> process(Query query, List<Document> documents) {
        Map<String, Document> bySource = new LinkedHashMap<>();
        for (Document d : documents) {
            bySource.putIfAbsent(RagDocuments.sourceKey(d), d);
        }
        List<Document> out = new ArrayList<>(bySource.size());
        for (Document d : bySource.values()) {
            Long parentId = RagDocuments.longMeta(d, RagDocuments.PARENT_CHUNK_ID);
            if (parentId != null && !d.getMetadata().containsKey(RagDocuments.PARENT_TEXT)) {
                String parentText = chunkStore.chunkText(parentId).orElse(null);
                if (parentText != null) {
                    out.add(RagDocuments.with(d, Map.of(RagDocuments.PARENT_TEXT, parentText)));
                    continue;
                }
            }
            out.add(d);
        }
        return out;
    }
}
