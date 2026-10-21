package com.interviewme.aichat.observability;

import java.util.List;

/**
 * Trace-level attributes of a conversational turn. Raw identifiers go in; the exporter
 * pseudonymises them ({@link Pseudonymizer}) before anything leaves the JVM, so callers
 * never have to remember to.
 *
 * @param sessionKind   PROFILE / JOB / … — mirrors {@code chat_session.session_kind}
 * @param tags          low-cardinality tags (never identifiers)
 */
public record TraceInfo(String sessionKind, List<String> tags) {

    public static TraceInfo of(String sessionKind, String... tags) {
        return new TraceInfo(sessionKind, List.of(tags));
    }
}
