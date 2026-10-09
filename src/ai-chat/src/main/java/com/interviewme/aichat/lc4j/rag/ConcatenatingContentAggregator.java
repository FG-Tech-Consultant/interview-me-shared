package com.interviewme.aichat.lc4j.rag;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.aggregator.ContentAggregator;
import dev.langchain4j.rag.query.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-024/L-026 — concatenates the retrievers' results in routing order, no fusion. Main's
 * SIMPLE and QUERY_ROUTING paths concatenated (a stock {@code DefaultContentAggregator} would
 * RRF-reorder the per-type lists).
 */
public final class ConcatenatingContentAggregator implements ContentAggregator {

    @Override
    public List<Content> aggregate(Map<Query, Collection<List<Content>>> queryToContents) {
        List<Content> out = new ArrayList<>();
        queryToContents.values().forEach(lists -> lists.forEach(out::addAll));
        return out;
    }
}
