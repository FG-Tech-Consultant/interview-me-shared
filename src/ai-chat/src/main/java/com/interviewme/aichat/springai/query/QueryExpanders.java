package com.interviewme.aichat.springai.query;

import com.interviewme.aichat.springai.rag.RagSideCalls;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.preretrieval.query.expansion.MultiQueryExpander;
import org.springframework.ai.rag.preretrieval.query.expansion.QueryExpander;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 S-023 (C9) — multi-query expansion on Spring AI's stock {@link MultiQueryExpander}
 * ({@code numberOfQueries = 3}, {@code includeOriginal = true}) with main's prompt text.
 *
 * <p>Differences forced by the stock component (recorded for COMPARISON.md):
 * <ul>
 *   <li>It sends ONE user message (the rendered template). Main sent its instruction as the
 *       system message and {@code "Query: <q>"} as the user message; the template below is that
 *       instruction followed by {@code "\n\nQuery: {query}"}, with {@code {number}} where main
 *       hard-coded 3 (the template must contain both placeholders).</li>
 *   <li>It keeps the variants only when the reply has EXACTLY 3 lines (else the original
 *       only); main tolerated blank lines. Main's line clean-up (strip {@code "1."}/{@code "2)"}
 *       numbering, drop lines of 5 chars or fewer) is applied to the variants it returns.</li>
 * </ul>
 * A failing call returns the original query only, like main. The client is the routed one,
 * attributed to the tenant ({@link RagSideCalls#attributedBuilder}).
 */
@Component
@Slf4j
public class QueryExpanders {

    public static final int NUMBER_OF_QUERIES = 3;

    /** Main's {@code MultiQueryExpander.SYSTEM_PROMPT}, then main's user line. */
    public static final PromptTemplate MULTI_QUERY_TEMPLATE = new PromptTemplate(
            "You are a query expansion assistant. Given a user query, generate exactly {number} alternative "
                    + "versions of the query that capture different perspectives or aspects. "
                    + "Each version should help find relevant documents that the original query might miss. "
                    + "Output ONLY the queries, one per line, numbered 1-{number}. Do not include explanations."
                    + "\n\nQuery: {query}");

    private final RagSideCalls calls;

    public QueryExpanders(RagSideCalls calls) {
        this.calls = calls;
    }

    /** The stock expander, built per tenant (its client carries the tenant attribution). */
    public MultiQueryExpander stock(Long tenantId) {
        return MultiQueryExpander.builder()
                .chatClientBuilder(calls.attributedBuilder(tenantId))
                .promptTemplate(MULTI_QUERY_TEMPLATE)
                .numberOfQueries(NUMBER_OF_QUERIES)
                .includeOriginal(true)
                .build();
    }

    /** Stock expansion plus main's line clean-up and failure fallback. First element = original. */
    public QueryExpander multiQuery(Long tenantId) {
        return query -> {
            try {
                List<Query> expanded = stock(tenantId).expand(query);
                List<Query> out = new ArrayList<>();
                out.add(query);
                for (Query q : expanded) {
                    if (q == query) continue;
                    String cleaned = q.text().trim().replaceFirst("^\\d+[.):\\-]?\\s*", "");
                    if (cleaned.length() > 5 && out.size() <= NUMBER_OF_QUERIES) {
                        out.add(q.mutate().text(cleaned).build());
                    }
                }
                log.info("Multi-query expansion: original='{}' expanded={}", truncate(query.text()), out.size() - 1);
                return out;
            } catch (Exception e) {
                log.warn("Multi-query expansion failed, using original only: {}", e.getMessage());
                return List.of(query);
            }
        };
    }

    private static String truncate(String s) {
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }
}
