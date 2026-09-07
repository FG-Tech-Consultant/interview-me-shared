package com.interviewme.aichat.dto.telemetry;

import com.interviewme.aichat.service.RagasEvaluationService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 050 — eval traffic must not be counted as conversation spend. */
class TelemetryFilterTest {

    private static TelemetryFilter filter(String requestKind, boolean includeEval) {
        return new TelemetryFilter(1L, null, null, requestKind, null, null, includeEval);
    }

    /**
     * The whole point of tagging judge calls: "what did this cost?" must not include the
     * cost of grading it. Before spec 050 these rows were UNSPECIFIED and inflated every
     * total silently.
     */
    @Test
    void evalTrafficIsExcludedByDefault() {
        assertThat(filter(null, false).excludeEvalTraffic()).isTrue();
    }

    @Test
    void preSpec050ConstructorDefaultsToExcludingEvalTraffic() {
        TelemetryFilter legacy = new TelemetryFilter(1L, null, null, null, null, null);
        assertThat(legacy.includeEvalTraffic()).isFalse();
        assertThat(legacy.excludeEvalTraffic()).isTrue();
    }

    @Test
    void evalTrafficCanBeIncludedExplicitly() {
        assertThat(filter(null, true).excludeEvalTraffic()).isFalse();
    }

    /** Asking for the eval kind is self-evidently a request to see it. */
    @Test
    void filteringOnTheEvalKindNeverExcludesIt() {
        assertThat(filter("RAGAS_EVAL", false).excludeEvalTraffic()).isFalse();
        assertThat(filter("ragas_eval", false).excludeEvalTraffic()).isFalse();
    }

    @Test
    void otherRequestKindsStillExcludeEvalTraffic() {
        assertThat(filter("PROFILE_CHAT", false).excludeEvalTraffic()).isTrue();
    }

    /**
     * The DTO layer must not depend on the service layer, so the kind is duplicated as a
     * literal. If they ever drift, the exclusion silently stops working — hence this test.
     */
    @Test
    void constantMatchesTheServiceThatWritesIt() {
        assertThat(TelemetryFilter.RAGAS_EVAL_KIND).isEqualTo(RagasEvaluationService.REQUEST_KIND);
    }
}
