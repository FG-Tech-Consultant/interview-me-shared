package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.rag.query.Metadata;
import dev.langchain4j.rag.query.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-020/L-023 — builds the query {@link Metadata} the RAG components read: the tenant
 * travels as the invocation parameter {@code tenant_id}; a HyDE query additionally carries
 * {@code hyde=true}.
 */
public final class RagQueries {

    public static final String HYDE_PARAM = "hyde";

    private RagQueries() {
    }

    public static Metadata metadata(UserMessage message, long tenantId) {
        InvocationParameters params = new InvocationParameters(Map.of(TenantFilters.TENANT_PARAM, tenantId));
        InvocationContext ctx = InvocationContext.builder().invocationParameters(params).build();
        return Metadata.builder().chatMessage(message).invocationContext(ctx).build();
    }

    /** A query for {@code text} with tenant {@code tenantId} (tests, reference twin). */
    public static Query query(String text, long tenantId) {
        return Query.from(text, metadata(UserMessage.from(text), tenantId));
    }

    /** Same metadata as {@code base}, plus one invocation parameter. */
    public static Metadata withParam(Metadata base, String key, Object value) {
        InvocationContext ctx = base.invocationContext();
        Map<String, Object> params = new HashMap<>();
        if (ctx != null && ctx.invocationParameters() != null) {
            params.putAll(ctx.invocationParameters().asMap());
        }
        params.put(key, value);
        InvocationContext next = (ctx != null ? ctx.toBuilder() : InvocationContext.builder())
                .invocationParameters(new InvocationParameters(params))
                .build();
        return Metadata.builder()
                .chatMessage(base.chatMessage())
                .systemMessage(base.systemMessage())
                .chatMemory(base.chatMemory())
                .invocationContext(next)
                .build();
    }

    /**
     * The queries of an aggregation in the transformer's order: the user's question first, then the
     * multi-query variants, then the HyDE passage. LangChain4j collects multi-query results in an
     * unordered map, and main's order is load-bearing (dedup keeps the first occurrence).
     */
    public static List<Query> ordered(Collection<Query> keys) {
        List<Query> out = new ArrayList<>();
        RagRun run = RagRun.current();
        if (run != null) {
            for (Query q : run.transformedQueries()) {
                if (keys.contains(q) && !out.contains(q)) out.add(q);
            }
        }
        for (Query q : keys) {
            if (!out.contains(q)) out.add(q);
        }
        // the question itself always first, HyDE passages always last
        Query original = original(out);
        out.remove(original);
        out.add(0, original);
        List<Query> hyde = out.stream().filter(RagQueries::isHyde).toList();
        out.removeAll(hyde);
        out.addAll(hyde);
        return out;
    }

    /** The user's question among {@code queries} (else the first non-HyDE query). */
    public static Query original(Collection<Query> queries) {
        RagRun run = RagRun.current();
        Query firstPlain = null;
        for (Query q : queries) {
            if (isHyde(q)) continue;
            if (run != null && run.question().equals(q.text())) return q;
            if (firstPlain == null) firstPlain = q;
        }
        return firstPlain != null ? firstPlain : queries.iterator().next();
    }

    public static boolean isHyde(Query query) {
        if (query == null || query.metadata() == null || query.metadata().invocationContext() == null) {
            return false;
        }
        InvocationParameters p = query.metadata().invocationContext().invocationParameters();
        return p != null && Boolean.TRUE.equals(p.get(HYDE_PARAM));
    }
}
