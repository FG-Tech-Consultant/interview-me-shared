package com.interviewme.aichat.springai.query;

import com.interviewme.aichat.springai.rag.RagSideCalls;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.preretrieval.query.expansion.MultiQueryExpander;
import org.springframework.ai.rag.preretrieval.query.expansion.QueryExpander;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Spec 053 S-023 (C9) — multi-query expansion as a Spring AI {@link QueryExpander}.
 *
 * <p>The request is main's ({@code c40dbcf} {@code MultiQueryExpander}): the instruction as
 * the system message and {@code "Query: <q>"} as the one user message, through the routed
 * client ({@link RagSideCalls#call}, tenant attribution, request kind {@code UNSPECIFIED}).
 * The reply is parsed with main's rule: non-blank lines, leading {@code 1.} / {@code 2)}
 * numbering stripped, lines of 5 chars or fewer dropped, at most 3 variants after the
 * original. A failing call returns the original query only.
 *
 * <p>Why not the stock {@link MultiQueryExpander}: it renders ONE user message from a
 * template (no system message) and keeps the variants only when the reply has exactly
 * {@code numberOfQueries} lines, so both the wire request and the variants would differ from
 * main. The parity rule (spec 053 1.1.0) prefers bypassing a framework default over a
 * behaviour change; the stock component is described in COMPARISON.md.
 */
@Component
@Slf4j
public class QueryExpanders {

    public static final int NUMBER_OF_QUERIES = 3;

    /** Main's {@code MultiQueryExpander.SYSTEM_PROMPT}, byte for byte. */
    public static final String SYSTEM_PROMPT = "You are a query expansion assistant. Given a user query, generate "
            + "exactly 3 alternative versions of the query that capture different perspectives or aspects. "
            + "Each version should help find relevant documents that the original query might miss. "
            + "Output ONLY the queries, one per line, numbered 1-3. Do not include explanations.";

    private final RagSideCalls calls;

    public QueryExpanders(RagSideCalls calls) {
        this.calls = calls;
    }

    /** Main's expansion: first element = the original query, then up to 3 variants in reply order. */
    public QueryExpander multiQuery(Long tenantId) {
        return query -> {
            List<Query> out = new ArrayList<>();
            out.add(query);
            try {
                String content = calls.call(tenantId, null, SYSTEM_PROMPT, "Query: " + query.text());
                List<String> expanded = parseQueries(content);
                for (String text : expanded.subList(0, Math.min(NUMBER_OF_QUERIES, expanded.size()))) {
                    out.add(query.mutate().text(text).build());
                }
                log.info("Multi-query expansion: original='{}' expanded={}", truncate(query.text()), out.size() - 1);
                return out;
            } catch (Exception e) {
                log.warn("Multi-query expansion failed, using original only: {}", e.getMessage());
                return List.of(query);
            }
        };
    }

    /** Main's {@code MultiQueryExpander.parseQueries}. */
    static List<String> parseQueries(String response) {
        return Arrays.stream(response.split("\n"))
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .map(line -> line.replaceFirst("^\\d+[.):\\-]?\\s*", ""))
                .filter(line -> !line.isEmpty() && line.length() > 5)
                .toList();
    }

    private static String truncate(String s) {
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }
}
