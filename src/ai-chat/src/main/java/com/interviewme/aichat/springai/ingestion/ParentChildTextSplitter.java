package com.interviewme.aichat.springai.ingestion;

import com.interviewme.aichat.service.ChunkingService;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.DocumentTransformer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-021 (C6) — main's parent-child chunking as a {@link DocumentTransformer}.
 * Spring AI's {@code TokenTextSplitter} splits by tokens into flat chunks; the RAG tables need
 * parent (context) and child (retrieval) chunks with main's exact boundaries, so this reuses
 * {@link ChunkingService#splitText} (pinned by {@code ChunkingServiceSplitTextTest}).
 *
 * <p>For each input document:
 * <ul>
 *   <li>blank text → nothing;</li>
 *   <li>at most {@value #PARENT_CHUNK_SIZE} chars → ONE chunk ({@link #ROLE_SINGLE}, index 0,
 *       the untrimmed text, embedded);</li>
 *   <li>otherwise parents of {@value #PARENT_CHUNK_SIZE}/{@value #OVERLAP} chars
 *       ({@link #ROLE_PARENT}, index = parent position, never embedded), each followed by its
 *       children of {@value #CHILD_CHUNK_SIZE}/{@value #CHILD_OVERLAP} chars
 *       ({@link #ROLE_CHILD}, a running index across parents, and {@link #PARENT_INDEX}).</li>
 * </ul>
 * The source document's metadata is copied onto every chunk.
 */
public class ParentChildTextSplitter implements DocumentTransformer {

    public static final int PARENT_CHUNK_SIZE = 2000;
    public static final int CHILD_CHUNK_SIZE = 500;
    public static final int OVERLAP = 100;
    public static final int CHILD_OVERLAP = OVERLAP / 2;

    /** Metadata: {@link #ROLE_SINGLE}, {@link #ROLE_PARENT} or {@link #ROLE_CHILD}. */
    public static final String CHUNK_ROLE = "chunk_role";
    /** Metadata on a child: position of its parent in the output. */
    public static final String PARENT_INDEX = "parent_index";
    public static final String ROLE_SINGLE = "single";
    public static final String ROLE_PARENT = "parent";
    public static final String ROLE_CHILD = "child";

    @Override
    public List<Document> apply(List<Document> documents) {
        List<Document> out = new ArrayList<>();
        for (Document source : documents) {
            String content = source.getText();
            if (content == null || content.isBlank()) {
                continue;
            }
            if (content.length() <= PARENT_CHUNK_SIZE) {
                out.add(chunk(source, content, ROLE_SINGLE, 0, null));
                continue;
            }
            List<String> parents = ChunkingService.splitText(content, PARENT_CHUNK_SIZE, OVERLAP);
            int childIndex = 0;
            for (int pi = 0; pi < parents.size(); pi++) {
                out.add(chunk(source, parents.get(pi), ROLE_PARENT, pi, null));
                for (String child : ChunkingService.splitText(parents.get(pi), CHILD_CHUNK_SIZE, CHILD_OVERLAP)) {
                    out.add(chunk(source, child, ROLE_CHILD, childIndex++, pi));
                }
            }
        }
        return out;
    }

    private static Document chunk(Document source, String text, String role, int index, Integer parentIndex) {
        Map<String, Object> md = new HashMap<>(source.getMetadata());
        md.put(CHUNK_ROLE, role);
        md.put(RagDocuments.CHUNK_INDEX, index);
        if (parentIndex != null) md.put(PARENT_INDEX, parentIndex);
        return new Document(text, md);
    }
}
