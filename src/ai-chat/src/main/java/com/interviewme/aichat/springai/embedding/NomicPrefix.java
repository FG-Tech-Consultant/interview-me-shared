package com.interviewme.aichat.springai.embedding;

/**
 * Spec 053 S-011 (C5) — the task prefixes {@code nomic-embed-text} expects. A query must be
 * embedded as {@code "search_query: <text>"} and a stored document as
 * {@code "search_document: <text>"}; mixing them up silently degrades retrieval.
 *
 * <p>Spring AI's {@code VectorStore} embeds internally (on {@code add} and
 * {@code similaritySearch}), so the store adapters apply these prefixes there: document on
 * add, query on search. The {@code EmbeddingClient} port stays raw (its callers prefix).
 *
 * <p>Idempotent: text that already carries the prefix is returned unchanged, so a caller
 * that pre-prefixed is never double-prefixed.
 */
public final class NomicPrefix {

    public static final String QUERY = "search_query: ";
    public static final String DOCUMENT = "search_document: ";

    private NomicPrefix() {
    }

    public static String query(String text) {
        return prefix(QUERY, text);
    }

    public static String document(String text) {
        return prefix(DOCUMENT, text);
    }

    private static String prefix(String prefix, String text) {
        String t = text == null ? "" : text;
        return t.startsWith(prefix) ? t : prefix + t;
    }
}
