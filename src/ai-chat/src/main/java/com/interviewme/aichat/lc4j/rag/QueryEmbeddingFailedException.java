package com.interviewme.aichat.lc4j.rag;

/**
 * Spec 053 L-022 — the query (or HyDE passage) could not be embedded. The vector lanes catch it and
 * contribute nothing, so lexical retrieval still runs (main skipped the vector lanes when the query
 * embedding failed).
 */
public class QueryEmbeddingFailedException extends RuntimeException {

    public QueryEmbeddingFailedException(Throwable cause) {
        super("query embedding failed: " + cause.getMessage(), cause);
    }
}
