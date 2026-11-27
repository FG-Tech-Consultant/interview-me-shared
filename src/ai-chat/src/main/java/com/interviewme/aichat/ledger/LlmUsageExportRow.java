package com.interviewme.aichat.ledger;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The slice of an {@code llm_usage_event} row that may leave the application. Deliberately has no field for
 * {@code prompt_hash} or {@code chat_session_id}: what is not read cannot be sent (LGPD rule of the repo).
 *
 * @param id           row id (BIGINT identity); the export cursor and the stable event id derive from it
 * @param createdAt    {@code created_at}, the instant the call was recorded
 * @param tenantId     {@code tenant_id}, sent as an opaque string
 * @param userId       {@code user_id}, null for anonymous visitor flows, sent as an opaque string
 * @param source       {@code PLATFORM_PROXY | BYOK_USER}
 * @param provider     provider as stored
 * @param model        model id as stored
 * @param requestKind  caller-supplied audit tag, becomes the ledger purpose
 * @param inputTokens  whole prompt (prompt-cache parts are already folded in; the table keeps no split)
 * @param outputTokens completion tokens
 * @param latencyMs    call latency, null on legacy rows
 * @param sessionKind  {@code PROFILE | JOB | VISITOR_PROFILE}, null for non-conversational kinds
 * @param turnIndex    1-based question number, null for non-conversational kinds
 * @param priced       false = model had no price entry, or a legacy pre-049 row
 * @param estInputCost list-price input cost snapshot
 * @param estOutputCost list-price output cost snapshot
 * @param estTotalCost list-price total cost snapshot
 * @param pricingModel price-table key actually matched
 */
public record LlmUsageExportRow(
        long id,
        Instant createdAt,
        long tenantId,
        Long userId,
        String source,
        String provider,
        String model,
        String requestKind,
        int inputTokens,
        int outputTokens,
        Integer latencyMs,
        String sessionKind,
        Integer turnIndex,
        boolean priced,
        BigDecimal estInputCost,
        BigDecimal estOutputCost,
        BigDecimal estTotalCost,
        String pricingModel) {
}
