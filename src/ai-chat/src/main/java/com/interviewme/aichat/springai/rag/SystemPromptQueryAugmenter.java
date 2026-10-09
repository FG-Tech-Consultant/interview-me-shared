package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.springai.rerank.CompressionPostProcessor;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.ai.rag.generation.augmentation.QueryAugmenter;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Spec 053 S-026 (C12) — renders the retrieved documents into main's context string and
 * puts it in the query / advisor context under {@link RagQueryContext#RAG_CONTEXT}, leaving
 * the user text UNCHANGED.
 *
 * <p>Spring AI's stock {@link ContextualQueryAugmenter} rewrites the USER message (context +
 * question in one template, and its own "outside the context" text when nothing was found).
 * Behind the claude-proxy the position of the context is load-bearing (the system prompt has
 * the rules), so on this branch the context goes to the system prompt: the caller reads
 * {@code rag_context} and hands it to the prompt assembler.
 *
 * <p>Format (main's, byte for byte): one {@code "--- TYPE ---\n<text>\n\n"} block per document
 * (the parent text for an expanded child), then the Graph RAG block from
 * {@link RagQueryContext#GRAPH_CONTEXT} plus {@code "\n"} when non-empty. No documents →
 * {@value #EMPTY_CONTEXT}. A single {@link CompressionPostProcessor#SYNTHESIZED} document is
 * already a rendered context and is used as is. The text is built by concatenation, never
 * through a template, so braces in documents cannot break rendering.
 */
@Component
@Slf4j
public class SystemPromptQueryAugmenter implements QueryAugmenter {

    /** Main's empty-retrieval sentinel (replaces {@code ContextualQueryAugmenter}'s empty-context text). */
    public static final String EMPTY_CONTEXT = "No specific information available.";

    @Override
    public Query augment(Query query, List<Document> documents) {
        Object graph = query.context().get(RagQueryContext.GRAPH_CONTEXT);
        String rendered = documents.isEmpty() ? EMPTY_CONTEXT : render(documents, graph instanceof String g ? g : "");
        try {
            query.context().put(RagQueryContext.RAG_CONTEXT, rendered);
        } catch (UnsupportedOperationException e) {
            log.warn("Query context is read-only; rag_context not recorded");
        }
        return query;
    }

    /** Main's block string. */
    public static String render(List<Document> documents, String graphContext) {
        if (documents.size() == 1 && Boolean.TRUE.equals(documents.get(0).getMetadata().get(CompressionPostProcessor.SYNTHESIZED))) {
            return documents.get(0).getText();
        }
        StringBuilder context = new StringBuilder();
        for (Document d : documents) {
            context.append("--- ").append(RagDocuments.type(d)).append(" ---\n")
                    .append(RagDocuments.contextText(d))
                    .append("\n\n");
        }
        if (graphContext != null && !graphContext.isEmpty()) {
            context.append(graphContext).append("\n");
        }
        return context.toString();
    }
}
