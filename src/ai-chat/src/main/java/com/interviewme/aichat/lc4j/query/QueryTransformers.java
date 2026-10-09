package com.interviewme.aichat.lc4j.query;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.input.PromptTemplate;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.query.transformer.ExpandingQueryTransformer;
import dev.langchain4j.rag.query.transformer.QueryTransformer;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Spec 053 L-023 (C9) — multi-query expansion on LangChain4j's stock
 * {@link ExpandingQueryTransformer}, adapted to main's {@code MultiQueryExpander} contract:
 * <ul>
 *   <li>same instruction text (rendered by a {@link PromptTemplate}; LangChain4j sends it as ONE
 *       user message where main sent system + user — behind the claude-proxy both are flattened
 *       into one prompt anyway);</li>
 *   <li>same parsing (numbering stripped, lines of 5 chars or less dropped) and at most 3 variants;</li>
 *   <li>the ORIGINAL query is kept first, and a failed LLM call yields the original only.</li>
 * </ul>
 * Variants keep the original query's metadata (tenant invocation parameter included).
 */
public final class QueryTransformers {

    public static final int MAX_EXPANSIONS = 3;

    /** Main's multi-query instruction, verbatim, followed by main's user line. */
    public static final String MULTI_QUERY_TEMPLATE = """
        You are a query expansion assistant. Given a user query, generate exactly 3 alternative \
        versions of the query that capture different perspectives or aspects. \
        Each version should help find relevant documents that the original query might miss. \
        Output ONLY the queries, one per line, numbered 1-3. Do not include explanations.

        Query: {{query}}""";

    private QueryTransformers() {
    }

    public static QueryTransformer multiQuery(ChatModel chatModel) {
        return new OriginalFirstExpandingQueryTransformer(chatModel);
    }

    /** Main's {@code MultiQueryExpander.parseQueries}. */
    public static List<String> parseQueries(String response) {
        if (response == null) return List.of();
        return Arrays.stream(response.split("\n"))
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .map(line -> line.replaceFirst("^\\d+[.):\\-]?\\s*", ""))
                .filter(line -> !line.isEmpty() && line.length() > 5)
                .toList();
    }

    @Slf4j
    static final class OriginalFirstExpandingQueryTransformer extends ExpandingQueryTransformer {

        OriginalFirstExpandingQueryTransformer(ChatModel chatModel) {
            super(chatModel, PromptTemplate.from(MULTI_QUERY_TEMPLATE), MAX_EXPANSIONS);
        }

        @Override
        public Collection<Query> transform(Query query) {
            List<Query> queries = new ArrayList<>();
            queries.add(query);
            try {
                for (Query variant : super.transform(query)) {
                    if (queries.size() > MAX_EXPANSIONS) break;
                    queries.add(variant);
                }
                log.info("Multi-query expansion: expanded={}", queries.size() - 1);
            } catch (Exception e) {
                log.warn("Multi-query expansion failed, using original only: {}", e.getMessage());
            }
            return queries;
        }

        @Override
        protected List<String> parse(String queries) {
            return parseQueries(queries);
        }
    }
}
