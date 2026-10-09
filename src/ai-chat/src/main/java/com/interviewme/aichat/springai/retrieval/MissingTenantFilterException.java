package com.interviewme.aichat.springai.retrieval;

/**
 * Spec 053 S-020 (C7) — thrown by the store adapters and the BM25 retrievers when a search
 * carries no {@code tenant_id == <id>} constraint. Tenant isolation is mandatory on every RAG
 * read: there is no "search all tenants" code path, so a missing tenant is a programming
 * error, never an empty result.
 */
public class MissingTenantFilterException extends IllegalArgumentException {

    public MissingTenantFilterException(String message) {
        super(message);
    }
}
