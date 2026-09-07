package com.interviewme.aichat.model;

import com.interviewme.aichat.dto.RagTraceDto;
import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Type;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Spec 043 — one row per answered public profile chat message. Persisted
 * asynchronously off the chat hot path (see {@code RagAuditService}) for every
 * message — default pipeline and strategy-selected alike — so we can build
 * history, compute statistics, and compare RAG approaches over time.
 *
 * <p>Not under the Hibernate tenant filter (like {@code LlmUsageEvent}); all
 * reads scope explicitly by {@code tenant_id}.
 */
@Entity
@Table(name = "rag_audit")
@Data
@NoArgsConstructor
public class RagAuditRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Spec 043 — short human-referenceable hash, generated before the async write. */
    @Column(name = "ref", length = 32)
    private String ref;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "profile_id", nullable = false)
    private Long profileId;

    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "chat_message_id")
    private Long chatMessageId;

    @Column(name = "visitor_id")
    private Long visitorId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "question", columnDefinition = "TEXT")
    private String question;

    /** Null = DEFAULT production pipeline (no explicit strategy on the wire). */
    @Column(name = "requested_strategy", length = 40)
    private String requestedStrategy;

    @Column(name = "resolved_path", length = 80)
    private String resolvedPath;

    @Column(name = "fallback_used", nullable = false)
    private boolean fallbackUsed;

    @Column(name = "fallback_reason", length = 500)
    private String fallbackReason;

    @Column(name = "retrieval_ms")
    private Integer retrievalMs;

    @Column(name = "total_ms")
    private Integer totalMs;

    @Column(name = "provider", length = 50)
    private String provider;

    @Column(name = "model", length = 100)
    private String model;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "total_tokens")
    private Integer totalTokens;

    @Column(name = "prompt_chars")
    private Integer promptChars;

    @Column(name = "prompt_tokens")
    private Integer promptTokens;

    @Type(JsonBinaryType.class)
    @Column(name = "prompt_breakdown", columnDefinition = "jsonb")
    private Map<String, Integer> promptBreakdown;

    @Column(name = "est_input_cost")
    private BigDecimal estInputCost;

    @Column(name = "est_output_cost")
    private BigDecimal estOutputCost;

    @Column(name = "est_total_cost")
    private BigDecimal estTotalCost;

    @Column(name = "pricing_model", length = 100)
    private String pricingModel;

    @Column(name = "unpriced", nullable = false)
    private boolean unpriced;

    /**
     * Spec 050 — content hash of the prompt TEMPLATE (rag-instructions.json), so the
     * quality scores below can be attributed to a prompt revision. Without it the
     * spec 043 scores were a time series with no independent variable.
     */
    @Column(name = "prompt_hash", length = 16)
    private String promptHash;

    /**
     * Share of the answer's atomic claims entailed by the retrieved context. Spec 050
     * replaced the holistic self-rating behind this column with real claim-level
     * decomposition, so values before and after that version are not comparable —
     * group by {@link #promptHash} and {@link #judgeModel} when charting across it.
     */
    @Column(name = "faithfulness")
    private Double faithfulness;

    /**
     * Spec 050 — now holds RAGAS <em>answer relevancy</em> (cosine between the question
     * and questions reverse-generated from the answer). Pre-050 it held a model's
     * opinion of context relevance; the column was kept rather than renamed so existing
     * dashboards keep resolving.
     */
    @Column(name = "relevance")
    private Double relevance;

    /**
     * @deprecated Legacy spec 043 axis with no RAGAS counterpart — it asked the same
     *     model the same question as faithfulness in different words. No longer written
     *     as of spec 050; historical rows keep their values.
     */
    @Deprecated
    @Column(name = "groundedness")
    private Double groundedness;

    /** Spec 050 — rank-weighted usefulness of retrieved chunks. Offline runs only. */
    @Column(name = "context_precision")
    private Double contextPrecision;

    /** Spec 050 — share of ground-truth claims the context covers. Offline runs only. */
    @Column(name = "context_recall")
    private Double contextRecall;

    /** Spec 050 — faithfulness denominator, kept so a score of 1.0 over 1 claim is distinguishable from 1.0 over 20. */
    @Column(name = "claims_total")
    private Integer claimsTotal;

    /** Spec 050 — faithfulness numerator. */
    @Column(name = "claims_supported")
    private Integer claimsSupported;

    /** Spec 050 — which model graded this row, so a judge swap is visible in the trend. */
    @Column(name = "judge_model", length = 100)
    private String judgeModel;

    @Type(JsonBinaryType.class)
    @Column(name = "trace", columnDefinition = "jsonb")
    private RagTraceDto trace;

    @Type(JsonBinaryType.class)
    @Column(name = "warnings", columnDefinition = "jsonb")
    private List<String> warnings;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = OffsetDateTime.now();
    }
}
