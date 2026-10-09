package com.interviewme.aichat.lc4j.query.routing;

import com.interviewme.aichat.model.ContentType;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.router.LanguageModelQueryRouter;

import java.util.Map;

/**
 * Spec 053 L-024 (C10) — the query router of the QUERY_ROUTING fallback plus the content type each
 * of its retrievers serves (for logging which types a question was routed to).
 */
public record ProfileQueryRouter(LanguageModelQueryRouter router, Map<ContentRetriever, ContentType> typeByRetriever) {
}
