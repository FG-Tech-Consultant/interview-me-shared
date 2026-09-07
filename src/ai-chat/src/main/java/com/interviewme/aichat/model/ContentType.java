package com.interviewme.aichat.model;

public enum ContentType {
    SKILL,
    STORY,
    PROJECT,
    JOB,
    EDUCATION,
    PROFILE_SUMMARY,
    LANGUAGE,
    /**
     * A company's job posting (vaga). Indexed in a SEPARATE scope: written to
     * content_embedding + document_chunk like candidate content, but explicitly
     * EXCLUDED from candidate-chat retrieval queries (see DocumentChunkRepository
     * / ContentEmbeddingRepository) so it never leaks into a candidate's Live
     * Resume chat. Reserved for future company↔candidate matching. (v1.63.0)
     */
    JOB_POSTING,
    /**
     * Spec 051 — the candidate's "who are you outside LinkedIn?" answer. Retrieved
     * for the candidate's own chat like any other profile content, but the context
     * block it produces is labelled so the system prompt can apply a narrower rule
     * to it: usable only when the visitor actually asks about life outside work,
     * never volunteered.
     */
    BEYOND_WORK
}
