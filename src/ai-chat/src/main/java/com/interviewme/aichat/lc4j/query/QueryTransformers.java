package com.interviewme.aichat.lc4j.query;

import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.query.transformer.QueryTransformer;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Spec 053 L-023 (C9) — multi-query expansion as a LangChain4j {@link QueryTransformer}, with main's
 * {@code MultiQueryExpander} contract:
 * <ul>
 *   <li>the same request: main's instruction as the SYSTEM message and {@code "Query: <q>"} as the
 *       user message. LangChain4j's stock {@code ExpandingQueryTransformer} renders one prompt
 *       template into a single user message, which changes what the model receives, so the call is
 *       made here (owner review 1.1.0: requests identical to {@code c40dbcf});</li>
 *   <li>same parsing (numbering stripped, lines of 5 chars or less dropped), no de-duplication, and
 *       at most 3 variants;</li>
 *   <li>the ORIGINAL query is kept first, and a failed LLM call yields the original only.</li>
 * </ul>
 * Variants keep the original query's metadata (tenant invocation parameter included).
 */
public final class QueryTransformers {

    public static final int MAX_EXPANSIONS = 3;

    /** Main's multi-query system prompt, verbatim. */
    public static final String SYSTEM_PROMPT = """
        You are a query expansion assistant. Given a user query, generate exactly 3 alternative \
        versions of the query that capture different perspectives or aspects. \
        Each version should help find relevant documents that the original query might miss. \
        Output ONLY the queries, one per line, numbered 1-3. Do not include explanations.""";

    private QueryTransformers() {
    }

    public static QueryTransformer multiQuery(ChatModel chatModel) {
        return new MultiQueryTransformer(chatModel);
    }

    /** Main's {@code MultiQueryExpander.parseQueries}. */
    public static List<String> parseQueries(String response) {
        return Arrays.stream(response.split("\n"))
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .map(line -> line.replaceFirst("^\\d+[.):\\-]?\\s*", ""))
                .filter(line -> !line.isEmpty() && line.length() > 5)
                .toList();
    }

    @Slf4j
    static final class MultiQueryTransformer implements QueryTransformer {

        private final ChatModel chatModel;

        MultiQueryTransformer(ChatModel chatModel) {
            this.chatModel = chatModel;
        }

        @Override
        public Collection<Query> transform(Query query) {
            List<Query> queries = new ArrayList<>();
            queries.add(query);
            try {
                String content = chatModel.chat(ChatRequest.builder()
                        .messages(SystemMessage.from(SYSTEM_PROMPT), UserMessage.from("Query: " + query.text()))
                        .build()).aiMessage().text();
                parseQueries(content).stream().limit(MAX_EXPANSIONS)
                        .forEach(text -> queries.add(Query.from(text, query.metadata())));
                log.info("Multi-query expansion: original='{}' expanded={}", truncate(query.text()), queries.size() - 1);
            } catch (Exception e) {
                log.warn("Multi-query expansion failed, using original only: {}", e.getMessage());
            }
            return queries;
        }

        private static String truncate(String s) {
            return s.length() > 50 ? s.substring(0, 50) + "..." : s;
        }
    }
}
