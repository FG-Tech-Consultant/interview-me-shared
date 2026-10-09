package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.service.GraphRagService;
import dev.langchain4j.rag.content.Content;

import java.util.List;

/**
 * Spec 053 L-026 (C12) — renders retrieved contents into main's exact context string:
 * {@code "--- TYPE ---\n<context text>\n\n"} per content, then (graph strategies only) the
 * {@code GraphRagService} block followed by {@code "\n"}; nothing retrieved = the sentinel
 * {@value #EMPTY}. The graph enrichment runs once per call and is recorded in the trace.
 */
public final class RagContextRenderer {

    public static final String EMPTY = "No specific information available.";

    private final GraphRagService graph;

    public RagContextRenderer(GraphRagService graph) {
        this.graph = graph;
    }

    public String render(List<Content> contents, boolean withGraph) {
        RagRun run = RagRun.current();
        if (contents.isEmpty()) {
            if (run != null) run.trace().addWarning("emptyRetrieval");
            return EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        for (Content c : contents) {
            sb.append("--- ").append(RagSegments.contentType(c.textSegment())).append(" ---\n")
              .append(RagSegments.contextText(c.textSegment()))
              .append("\n\n");
        }
        if (withGraph) {
            String g = graphContext(contents, run);
            if (!g.isEmpty()) {
                sb.append(g).append("\n");
            }
        }
        return sb.toString();
    }

    private String graphContext(List<Content> contents, RagRun run) {
        if (graph == null || run == null) {
            return "";
        }
        if (run.graphDone()) {
            return run.graphContext();
        }
        long t0 = System.nanoTime();
        List<String> texts = contents.stream().map(c -> c.textSegment().text()).toList();
        GraphRagService.GraphContext ctx = graph.enrichWithGraphContext(run.question(), texts);
        run.trace().setGraph(ctx);
        String g = graph.buildGraphContextString(ctx);
        run.trace().addStageLatency("graph", (System.nanoTime() - t0) / 1_000_000);
        run.graph(g == null ? "" : g);
        return run.graphContext();
    }
}
