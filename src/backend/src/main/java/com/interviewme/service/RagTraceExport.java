package com.interviewme.service;

import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.observability.ObservationLevel;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.service.RagTrace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * impl/langfuse — maps the Spec 043 {@link RagTrace} collector onto the retrieval
 * observation. main serialised the same collector into {@code rag_audit.trace} (jsonb);
 * here its numbers become filterable metadata and its final candidates the observation
 * output, so the Langfuse trace view shows what the {@code rag_audit} console showed.
 *
 * <p>Uses the BOUNDED dto (snippets capped at 300 chars) — the full chunk text is the
 * candidate's own profile, but there is no reason to ship 15 k chars per turn twice
 * (the generation input already carries the rendered CONTEXT).
 */
public final class RagTraceExport {

    private RagTraceExport() {
    }

    public static void annotate(ObservedSpan retrieval, RagTrace trace) {
        try {
            RagTraceDto dto = trace.toDto(true);
            retrieval.metadata("strategy", dto.strategy())
                .metadata("resolved_path", dto.resolvedPath())
                .metadata("fallback_used", dto.fallbackUsed())
                .metadata("hyde_used", dto.hydeUsed())
                .metadata("multi_query_variants", dto.multiQueryVariants() == null ? 0 : dto.multiQueryVariants().size())
                .metadata("funnel", dto.funnel())
                .metadata("stage_latencies_ms", dto.stageLatencies())
                .metadata("warnings", dto.warnings());
            if (dto.fallbackUsed()) {
                retrieval.level(ObservationLevel.WARNING, "retrieval fallback: " + dto.fallbackReason());
            }
            List<RagTraceDto.DocRef> finalDocs = dto.postRerank() != null && !dto.postRerank().isEmpty()
                ? dto.postRerank() : dto.preRerank();
            if (finalDocs != null) {
                List<Map<String, Object>> out = new ArrayList<>();
                for (RagTraceDto.DocRef d : finalDocs) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("type", d.type());
                    m.put("id", d.id());
                    m.put("bm25Rank", d.bm25Rank());
                    m.put("vectorRank", d.vectorRank());
                    m.put("rrfScore", d.rrfScore());
                    m.put("rerankScore", d.rerankScore());
                    m.put("snippet", d.snippet());
                    out.add(m);
                }
                retrieval.output(out);
            }
        } catch (RuntimeException ignored) {
            // telemetry never breaks the turn
        }
    }
}
