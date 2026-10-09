package com.interviewme.aichat.lc4j.retrieval;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-022 (C8) — post-steps applied to the fused hybrid list, exactly as on main:
 * a child chunk gets its parent's text as context text ({@link #expand}), and rows of the same
 * source document collapse to the first ({@link #dedupBySource}, key {@code TYPE:contentId}).
 * Custom in both frameworks (neither has parent-child expansion over these tables).
 */
public final class ParentExpansion {

    private ParentExpansion() {
    }

    public static List<Content> expand(List<Content> fused, long tenantId, DocumentChunkStore chunks) {
        List<Content> out = new ArrayList<>(fused.size());
        for (Content c : fused) {
            TextSegment s = c.textSegment();
            Long parentId = RagSegments.parentChunkId(s);
            if (parentId != null) {
                TextSegment expanded = chunks.parentText(tenantId, parentId)
                        .map(text -> RagSegments.withParentText(s, text))
                        .orElse(s);
                out.add(expanded == s ? c : Content.from(expanded, c.metadata()));
            } else {
                out.add(c);
            }
        }
        return out;
    }

    public static List<Content> dedupBySource(List<Content> contents) {
        Map<String, Content> bySource = new LinkedHashMap<>();
        for (Content c : contents) {
            bySource.putIfAbsent(RagSegments.sourceKey(c.textSegment()), c);
        }
        return new ArrayList<>(bySource.values());
    }
}
