package com.interviewme.aichat.lc4j.retrieval;

/**
 * Spec 053 L-020 (C7) — thrown when a search reaches a store adapter (or a lexical retriever)
 * without a {@code tenant_id} equality filter. Turns a forgotten filter into a loud failure
 * instead of a silent cross-tenant read.
 */
public class MissingTenantFilterException extends IllegalStateException {

    public MissingTenantFilterException(String message) {
        super(message);
    }
}
