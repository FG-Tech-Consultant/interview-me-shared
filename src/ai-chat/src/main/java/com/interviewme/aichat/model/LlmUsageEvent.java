package com.interviewme.aichat.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Wave 39 — one row per successful LLM completion. Persisted by
 * {@code LlmRouterService.invoke} after the provider returns. Used for:
 *
 * <ul>
 *   <li>Platform-wide consumption reporting (admin {@code /api/admin/usage}).</li>
 *   <li>Per-user BYOK monthly cap enforcement (UsageQueryService.getMonthlyTokensForUser).</li>
 *   <li>Forensics ("which call kind ate the budget?").</li>
 * </ul>
 *
 * <p>Intentionally NOT under the Hibernate {@code tenantFilter}: admin queries
 * roll up across tenants, and the BYOK cap is a per-user invariant that doesn't
 * need tenant scoping (the user_id alone is unique). All controller-facing reads
 * still scope to the caller's tenant via explicit {@code WHERE tenant_id = ?}.
 */
@Entity
@Table(name = "llm_usage_event")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LlmUsageEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    /** Nullable: anonymous / unauthenticated visitor flows have no user. */
    @Column(name = "user_id")
    private Long userId;

    /** {@code PLATFORM_PROXY} | {@code BYOK}. */
    @Column(name = "source", nullable = false, length = 20)
    private String source;

    @Column(name = "provider", nullable = false, length = 50)
    private String provider;

    @Column(name = "model", nullable = false, length = 100)
    private String model;

    @Column(name = "request_kind", nullable = false, length = 50)
    private String requestKind;

    @Column(name = "input_tokens", nullable = false)
    private Integer inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private Integer outputTokens;

    @Column(name = "total_tokens", nullable = false)
    private Integer totalTokens;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    // impl/langfuse — the Spec 049/050 columns below (conversation coordinates, cost
    // snapshot, prompt hash) are no longer written: that analytics moved to Langfuse
    // traces. They stay mapped so historical rows remain readable; inserts get the
    // @PrePersist / DB defaults (0 cost, priced=false, NULL scope).

    /**
     * Spec 049 — conversation this call belongs to, or null for non-conversational
     * kinds (job description generation, salary suggestion, LinkedIn draft...).
     * Populated from {@code LlmUsageContext}, which the chat services open around
     * the whole turn so RAG-side calls land on the same conversation.
     */
    @Column(name = "chat_session_id")
    private Long chatSessionId;

    /** Spec 049 — denormalized {@code PROFILE | JOB | VISITOR_PROFILE}. */
    @Column(name = "session_kind", length = 20)
    private String sessionKind;

    /**
     * Spec 049 — 1-based question number inside the conversation. Several events
     * may share one turn_index (HyDE rewrite + rerank + answer); that is what
     * makes "cost per question" add up correctly.
     */
    @Column(name = "turn_index")
    private Integer turnIndex;

    /** Spec 049 — estimated USD cost at list prices, snapshotted at write time. */
    @Column(name = "est_input_cost", nullable = false, precision = 14, scale = 8)
    private BigDecimal estInputCost;

    @Column(name = "est_output_cost", nullable = false, precision = 14, scale = 8)
    private BigDecimal estOutputCost;

    @Column(name = "est_total_cost", nullable = false, precision = 14, scale = 8)
    private BigDecimal estTotalCost;

    /**
     * Spec 050 — short content hash of the prompt TEMPLATE behind this call, so a
     * cost or quality shift can be attributed to a specific prompt revision. Null for
     * calls with no versioned template (HyDE rewrite, rerank) and for legacy rows.
     */
    @Column(name = "prompt_hash", length = 16)
    private String promptHash;

    /** Price-table key actually matched (lenient lookup may differ from {@link #model}). */
    @Column(name = "pricing_model", length = 100)
    private String pricingModel;

    /** false = the model had no price entry, or this is a legacy pre-049 row. */
    @Column(name = "priced", nullable = false)
    private Boolean priced;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = OffsetDateTime.now();
        if (inputTokens == null) inputTokens = 0;
        if (outputTokens == null) outputTokens = 0;
        if (totalTokens == null) totalTokens = inputTokens + outputTokens;
        // Spec 049 — cost columns are NOT NULL so SUM() never has to COALESCE.
        if (estInputCost == null) estInputCost = BigDecimal.ZERO;
        if (estOutputCost == null) estOutputCost = BigDecimal.ZERO;
        if (estTotalCost == null) estTotalCost = BigDecimal.ZERO;
        if (priced == null) priced = Boolean.FALSE;
    }
}
