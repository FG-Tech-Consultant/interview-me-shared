package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 S-026 (C12) — Graph RAG enrichment (LadybugDB, unchanged {@link GraphRagService})
 * as a {@link DocumentPostProcessor}: it reads the selected documents' texts, records the
 * graph context in the turn's {@link RagTrace}, and stores the rendered
 * {@code --- Graph Context ---} block under {@link RagQueryContext#GRAPH_CONTEXT} for
 * {@link SystemPromptQueryAugmenter}. The documents pass through unchanged. No documents → no
 * enrichment (main returned the empty sentinel before the graph step).
 */
@Component
public class GraphContextPostProcessor implements DocumentPostProcessor {

    private final GraphRagService graphRagService;

    public GraphContextPostProcessor(GraphRagService graphRagService) {
        this.graphRagService = graphRagService;
    }

    @Override
    public List<Document> process(Query query, List<Document> documents) {
        if (documents.isEmpty()) {
            return documents;
        }
        GraphRagService.GraphContext ctx = enrich(query.text(), documents, RagQueryContext.trace(query));
        query.context().put(RagQueryContext.GRAPH_CONTEXT, render(ctx));
        return documents;
    }

    /** Enriches from the documents' own texts and records the graph on {@code trace} (nullable). */
    public GraphRagService.GraphContext enrich(String question, List<Document> documents, RagTrace trace) {
        List<String> texts = new ArrayList<>(documents.size());
        for (Document d : documents) texts.add(d.getText());
        GraphRagService.GraphContext ctx = graphRagService.enrichWithGraphContext(question, texts);
        if (trace != null) trace.setGraph(ctx);
        return ctx;
    }

    /** The rendered {@code --- Graph Context ---} block ("" when the graph found nothing). */
    public String render(GraphRagService.GraphContext ctx) {
        return graphRagService.buildGraphContextString(ctx);
    }
}
