package com.interviewme.aichat.lc4j.ingestion;

import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.ChunkingService;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 L-021 (C6) — main's parent-child chunking as a LangChain4j {@link DocumentSplitter}.
 * The boundaries come from {@link ChunkingService#splitText} itself, so they are identical:
 * <ul>
 *   <li>content up to {@value #PARENT_CHUNK_SIZE} chars → ONE chunk (index 0, no parent);</li>
 *   <li>longer content → parents of {@value #PARENT_CHUNK_SIZE}/{@value #OVERLAP}, each stored at once
 *       WITHOUT an embedding through {@link DocumentChunkStore#addParent} (parents are context, not
 *       retrieval targets), and children of {@value #CHILD_CHUNK_SIZE}/{@code OVERLAP/2} returned as
 *       segments carrying {@code parent_chunk_id} and a running {@code chunk_index}.</li>
 * </ul>
 * Only the returned segments are embedded and stored by the ingestor. The splitter therefore has a
 * side effect (the parent rows) — LangChain4j's splitter SPI has no notion of un-embedded parents.
 */
public final class ParentChildDocumentSplitter implements DocumentSplitter {

    public static final int PARENT_CHUNK_SIZE = 2000;
    public static final int CHILD_CHUNK_SIZE = 500;
    public static final int OVERLAP = 100;

    private final DocumentChunkStore store;

    public ParentChildDocumentSplitter(DocumentChunkStore store) {
        this.store = store;
    }

    @Override
    public List<TextSegment> split(Document document) {
        String content = document.text();
        Metadata base = document.metadata();
        if (content.length() <= PARENT_CHUNK_SIZE) {
            return List.of(segment(content, base, null, 0));
        }
        long tenantId = base.getLong(RagSegments.TENANT_ID);
        ContentType type = ContentType.valueOf(base.getString(RagSegments.CONTENT_TYPE));
        long contentId = base.getLong(RagSegments.CONTENT_ID);

        List<TextSegment> children = new ArrayList<>();
        List<String> parents = ChunkingService.splitText(content, PARENT_CHUNK_SIZE, OVERLAP);
        int childIndex = 0;
        for (int pi = 0; pi < parents.size(); pi++) {
            String parentText = parents.get(pi);
            Long parentId = store.addParent(tenantId, type, contentId, pi, parentText);
            for (String childText : ChunkingService.splitText(parentText, CHILD_CHUNK_SIZE, OVERLAP / 2)) {
                children.add(segment(childText, base, parentId, childIndex++));
            }
        }
        return children;
    }

    private static TextSegment segment(String text, Metadata base, Long parentId, int index) {
        Metadata m = base.copy();
        if (parentId != null) {
            m.put(RagSegments.PARENT_CHUNK_ID, parentId.longValue());
        }
        m.put(RagSegments.CHUNK_INDEX, index);
        return TextSegment.from(text, m);
    }
}
