package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentType;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.lang.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Spec 053 S-020 (C7) — walks a portable {@link Filter.Expression} and reduces it to the
 * {@link Scope} the existing native repository methods can serve. Supported grammar:
 * <pre>
 *   expr  := term | expr AND expr | ( expr )
 *   term  := tenant_id == N
 *          | content_type == 'T' | content_type != 'JOB_POSTING' | content_type IN ['T', ..]
 *          | content_id == N                      (deletes only)
 * </pre>
 * Anything else (OR, NOT, other keys or operators) is rejected with
 * {@link UnsupportedOperationException}: the adapter never silently widens a filter.
 * A filter without {@code tenant_id ==} throws {@link MissingTenantFilterException}.
 *
 * <p>Note on {@code content_type != 'JOB_POSTING'}: the type-less repository queries
 * ({@code findTopKBySimilarity}, {@code findByVectorSimilarity}, the BM25 lanes) always
 * exclude JOB_POSTING in SQL, so a tenant-only filter is served with that exclusion too.
 */
public final class FilterExpressionTranslator {

    /**
     * The reduced filter.
     *
     * @param tenantId     mandatory tenant
     * @param includeTypes content types to restrict to (null = every candidate-chat type)
     * @param contentId    single content id (deletes), or null
     */
    public record Scope(long tenantId, @Nullable Set<ContentType> includeTypes, @Nullable Long contentId) {

        public boolean typeRestricted() {
            return includeTypes != null;
        }
    }

    private FilterExpressionTranslator() {
    }

    public static Scope translate(@Nullable Filter.Expression expression) {
        if (expression == null) {
            throw new MissingTenantFilterException("RAG search without a filter expression: tenant_id == <id> is required");
        }
        Acc acc = new Acc();
        walk(expression, acc);
        if (acc.tenantId == null) {
            throw new MissingTenantFilterException("RAG filter has no tenant_id == <id> constraint: " + expression);
        }
        return new Scope(acc.tenantId, acc.includeTypes, acc.contentId);
    }

    /** The tenant of {@code expression}, or null when it has none (no exception). */
    @Nullable
    public static Long tenantOf(@Nullable Object expression) {
        if (!(expression instanceof Filter.Expression e)) return null;
        try {
            return translate(e).tenantId();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static final class Acc {
        Long tenantId;
        Set<ContentType> includeTypes;
        Long contentId;
    }

    private static void walk(Filter.Operand operand, Acc acc) {
        if (operand instanceof Filter.Group g) {
            walk(g.content(), acc);
            return;
        }
        if (!(operand instanceof Filter.Expression e)) {
            throw new UnsupportedOperationException("Unsupported filter operand: " + operand);
        }
        switch (e.type()) {
            case AND -> {
                walk(e.left(), acc);
                walk(e.right(), acc);
            }
            case EQ -> eq(key(e), value(e), acc);
            case NE -> ne(key(e), value(e));
            case IN -> in(key(e), value(e), acc);
            default -> throw new UnsupportedOperationException("Unsupported filter operator " + e.type() + " in " + e);
        }
    }

    private static void eq(String key, Object value, Acc acc) {
        switch (key) {
            case RagDocuments.TENANT_ID -> {
                long t = asLong(value, key);
                if (acc.tenantId != null && acc.tenantId != t) {
                    throw new UnsupportedOperationException("Conflicting tenant_id constraints");
                }
                acc.tenantId = t;
            }
            case RagDocuments.CONTENT_TYPE -> restrict(acc, Set.of(asType(value)));
            case RagDocuments.CONTENT_ID -> acc.contentId = asLong(value, key);
            default -> throw new UnsupportedOperationException("Unsupported filter key: " + key);
        }
    }

    private static void ne(String key, Object value) {
        if (RagDocuments.CONTENT_TYPE.equals(key) && asType(value) == ContentType.JOB_POSTING) {
            return; // always applied by the candidate-chat SQL
        }
        throw new UnsupportedOperationException("Only content_type != 'JOB_POSTING' is supported, got " + key + " != " + value);
    }

    private static void in(String key, Object value, Acc acc) {
        if (!RagDocuments.CONTENT_TYPE.equals(key)) {
            throw new UnsupportedOperationException("IN is only supported on content_type, got " + key);
        }
        Collection<?> values = value instanceof Collection<?> c ? c : List.of(value);
        Set<ContentType> types = new LinkedHashSet<>();
        for (Object v : values) types.add(asType(v));
        restrict(acc, types);
    }

    private static void restrict(Acc acc, Set<ContentType> types) {
        if (acc.includeTypes == null) {
            acc.includeTypes = new LinkedHashSet<>(types);
        } else {
            acc.includeTypes.retainAll(types);
        }
    }

    private static String key(Filter.Expression e) {
        if (e.left() instanceof Filter.Key k) {
            return k.key();
        }
        throw new UnsupportedOperationException("Left operand must be a key: " + e);
    }

    private static Object value(Filter.Expression e) {
        if (e.right() instanceof Filter.Value v) {
            return v.value();
        }
        throw new UnsupportedOperationException("Right operand must be a value: " + e);
    }

    private static long asLong(Object value, String key) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        throw new UnsupportedOperationException(key + " must be numeric, got " + value);
    }

    private static ContentType asType(Object value) {
        if (value instanceof ContentType t) return t;
        try {
            return ContentType.valueOf(String.valueOf(value).trim());
        } catch (IllegalArgumentException e) {
            throw new UnsupportedOperationException("Unknown content_type: " + value);
        }
    }
}
