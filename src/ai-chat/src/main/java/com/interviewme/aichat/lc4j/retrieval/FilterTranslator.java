package com.interviewme.aichat.lc4j.retrieval;

import com.interviewme.aichat.model.ContentType;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsIn;
import dev.langchain4j.store.embedding.filter.comparison.IsNotEqualTo;
import dev.langchain4j.store.embedding.filter.logical.And;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Spec 053 L-020 (C7) — translates a LangChain4j metadata {@link Filter} into the parameters of
 * the EXISTING native repository queries. No SQL is generated.
 *
 * <p>Accepted grammar (anything else is rejected with {@link IllegalArgumentException}):
 * <pre>
 *   filter   := clause | And(filter, filter)
 *   clause   := IsEqualTo("tenant_id", number)                 -- REQUIRED, exactly one tenant
 *             | IsNotEqualTo("content_type", "JOB_POSTING")
 *             | IsEqualTo("content_type", type)
 *             | IsIn("content_type", [types])
 * </pre>
 * A filter without the tenant clause throws {@link MissingTenantFilterException}. An unrestricted
 * {@code content_type} must carry the JOB_POSTING exclusion, because the only "all types" queries
 * that exist ({@code findTopKBySimilarity}, {@code findByVectorSimilarity}) always exclude it.
 */
public final class FilterTranslator {

    private FilterTranslator() {
    }

    /**
     * @param tenantId      the tenant every result must belong to
     * @param contentTypes  the allowed types (in filter order), or {@code null} for "any candidate type"
     */
    public record TenantQuery(long tenantId, List<String> contentTypes) {
        public boolean anyType() {
            return contentTypes == null;
        }
    }

    public static TenantQuery translate(Filter filter) {
        if (filter == null) {
            throw new MissingTenantFilterException("search without a tenant_id filter refused");
        }
        List<Filter> clauses = new ArrayList<>();
        flatten(filter, clauses);

        Long tenant = null;
        boolean excludesJobPosting = false;
        Set<String> types = null;
        for (Filter clause : clauses) {
            if (clause instanceof IsEqualTo eq && RagSegments.TENANT_ID.equals(eq.key())) {
                long value = asLong(eq.comparisonValue());
                if (tenant != null && tenant != value) {
                    throw new IllegalArgumentException("conflicting tenant_id clauses: " + tenant + " and " + value);
                }
                tenant = value;
            } else if (clause instanceof IsNotEqualTo ne && RagSegments.CONTENT_TYPE.equals(ne.key())
                    && ContentType.JOB_POSTING.name().equals(String.valueOf(ne.comparisonValue()))) {
                excludesJobPosting = true;
            } else if (clause instanceof IsEqualTo eq && RagSegments.CONTENT_TYPE.equals(eq.key())) {
                types = intersect(types, List.of(String.valueOf(eq.comparisonValue())));
            } else if (clause instanceof IsIn in && RagSegments.CONTENT_TYPE.equals(in.key())) {
                types = intersect(types, in.comparisonValues().stream().map(String::valueOf).toList());
            } else {
                throw new IllegalArgumentException("unsupported filter clause for the RAG stores: " + clause);
            }
        }
        if (tenant == null) {
            throw new MissingTenantFilterException("search without a tenant_id filter refused: " + filter);
        }
        if (types == null) {
            if (!excludesJobPosting) {
                throw new IllegalArgumentException(
                        "an unrestricted content_type must exclude JOB_POSTING (candidate scope): " + filter);
            }
            return new TenantQuery(tenant, null);
        }
        if (excludesJobPosting) {
            types.remove(ContentType.JOB_POSTING.name());
        }
        return new TenantQuery(tenant, List.copyOf(types));
    }

    private static void flatten(Filter f, List<Filter> out) {
        if (f instanceof And and) {
            flatten(and.left(), out);
            flatten(and.right(), out);
        } else {
            out.add(f);
        }
    }

    private static Set<String> intersect(Set<String> current, List<String> values) {
        Set<String> next = new LinkedHashSet<>(values);
        if (current != null) {
            next.retainAll(current);
        }
        return next;
    }

    private static long asLong(Object v) {
        if (v instanceof Number n) {
            return n.longValue();
        }
        throw new IllegalArgumentException("tenant_id must be numeric, got " + v);
    }
}
