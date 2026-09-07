package com.interviewme.aichat.dto.telemetry;

import java.time.OffsetDateTime;

/**
 * Spec 049 — the filter every telemetry query is scoped by.
 *
 * <p>{@code tenantId == null} means <b>platform scope</b> (all tenants) and is only
 * ever produced by {@code LlmTelemetryService} after the caller has been authorised
 * for it — the repository itself makes no authorisation decision.
 *
 * <p>The three optional string filters are exact matches; null means "no filter".
 */
public record TelemetryFilter(
    Long tenantId,
    OffsetDateTime from,
    OffsetDateTime to,
    String requestKind,
    String model,
    String sessionKind,
    boolean includeEvalTraffic
) {
    /**
     * Pre-spec-050 arity — defaults to EXCLUDING eval traffic, which is what every
     * existing call site means by "what did this cost?".
     */
    public TelemetryFilter(Long tenantId, OffsetDateTime from, OffsetDateTime to,
                           String requestKind, String model, String sessionKind) {
        this(tenantId, from, to, requestKind, model, sessionKind, false);
    }

    public boolean platformScope() {
        return tenantId == null;
    }

    /**
     * Spec 050 — whether the RAGAS judge's own calls must be filtered out.
     *
     * <p>Quality grading is infrastructure spend, not conversation spend, so it is
     * excluded by default: leaving it in double-counts every graded message and makes
     * "cost per question" wrong by roughly the judge's share. Asking for the eval kind
     * explicitly is self-evidently a request to see it, so that case never excludes.
     */
    public boolean excludeEvalTraffic() {
        return !includeEvalTraffic && !RAGAS_EVAL_KIND.equalsIgnoreCase(requestKind);
    }

    /**
     * Mirrors {@code RagasEvaluationService.REQUEST_KIND}. Duplicated as a literal
     * rather than imported because this DTO package must not depend on the service
     * layer; the constant is covered by a test that asserts the two stay equal.
     */
    public static final String RAGAS_EVAL_KIND = "RAGAS_EVAL";
}
