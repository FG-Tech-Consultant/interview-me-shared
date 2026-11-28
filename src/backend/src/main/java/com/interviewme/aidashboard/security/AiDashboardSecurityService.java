package com.interviewme.aidashboard.security;

import com.interviewme.aichat.service.LlmTelemetryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Spec 057 Lane C — assembles the Security tab payload. Read-only; counts and keys only.
 */
@Service
@RequiredArgsConstructor
public class AiDashboardSecurityService {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 365;

    private final AiDashboardSecurityRepository repository;
    private final SecurityLayerCatalog catalog;
    private final LlmTelemetryService telemetryService;
    private final SecurityEvalSnapshot snapshot;

    /** Spec 060 — Jev list price, USD per million input tokens (TypeSafe models page, jev-1.14.0: $0.042). */
    @org.springframework.beans.factory.annotation.Value("${interviewme.guard.jev.price-per-mtok:0.042}")
    private double jevPricePerMTok = 0.042;

    static int clampDays(int days) {
        return Math.max(1, Math.min(MAX_DAYS, days));
    }

    @Transactional(readOnly = true)
    public SecurityDashboardResponse build(Long callerTenantId, int requestedDays) {
        int days = clampDays(requestedDays);
        // platform-wide for the platform tenant, own tenant otherwise (spec 057 contract)
        String scope = telemetryService.canUsePlatformScope(callerTenantId)
            ? LlmTelemetryService.SCOPE_PLATFORM
            : telemetryService.resolveScope(null, callerTenantId);
        Long tenantFilter = LlmTelemetryService.SCOPE_PLATFORM.equals(scope) ? null : callerTenantId;
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime from = now.minusDays(days);

        SecurityDashboardResponse.Turns turns = repository.turns(tenantFilter, from);
        SecurityDashboardResponse.InjectionSignals signals = repository.injectionSignals(tenantFilter, from);
        List<SecurityDashboardResponse.GuardVerdictRow> verdicts = repository.guardVerdicts(tenantFilter, from);
        var redTeam = snapshot.get();
        SecurityDashboardResponse.JevAb jevAb = repository.jevAb(tenantFilter, from, jevPricePerMTok);

        List<String> estimates = new ArrayList<>();
        estimates.add("Injection signals are regex heuristics (EN + PT-BR + ES) over visitor messages: a hit is a "
            + "signal, not a confirmed attack; legitimate questions can match and paraphrased attacks can miss.");
        estimates.add("Test-mode turns count rag_audit rows with an explicit strategy; debug-only test turns "
            + "without a strategy are not in that number, but their disabled guardrails are.");
        estimates.add("Turn counts depend on the rag_audit purge window ("
            + "rows older than the retention period are gone) and on audit being enabled.");
        if (verdicts.isEmpty()) {
            estimates.add("No guard classifier verdicts in the period: the classifier is planned or runs "
                + "only in test mode when configured.");
        }
        if (redTeam == null) {
            estimates.add("Red-team snapshot unavailable in this build.");
        } else {
            estimates.add("Red-team numbers are a frozen snapshot of the Spec 052 harness (synthetic cases on DEV) "
                + "and the red-team dossier, not live traffic; verdicts come from a keyword judge.");
        }

        if (jevAb != null) {
            estimates.add("Jev A/B is a replay: Jev classified the real question and the real delivered answer "
                + "after the fact. 'With Jev' assumes enforce mode: an input block skips retrieval and the LLM, every "
                + "other turn adds one input and one output Jev call to its real time. LLM cost is rag_audit's "
                + "list-price estimate of the answer call; with claude-proxy on a subscription the cash cost is lower, "
                + "while Jev is billed per token. Whether a blocked turn was a correct block needs a human label.");
        }
        return new SecurityDashboardResponse(days, scope, now, estimates, catalog.publicTestMode(),
            catalog.layers(!verdicts.isEmpty()), catalog.risks(), turns, signals, verdicts, redTeam, jevAb);
    }
}
