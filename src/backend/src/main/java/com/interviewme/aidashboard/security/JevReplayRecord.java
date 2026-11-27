package com.interviewme.aidashboard.security;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Type;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Spec 060 — mapping of {@code jev_replay} (Liquibase {@code 20261125230000-create-jev-replay.xml}).
 * {@link JevReplayService} writes it with JDBC and the Security tab reads it with JDBC; the entity exists so
 * the schema is declared next to the code (and so test databases built from entities have the table).
 * Verdicts and numbers only, never message text.
 */
@Entity
@Table(name = "jev_replay")
@Data
@NoArgsConstructor
public class JevReplayRecord {

    @Id
    @Column(name = "rag_audit_id")
    private Long ragAuditId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "replayed_at", nullable = false, columnDefinition = "timestamptz default now()")
    private OffsetDateTime replayedAt = OffsetDateTime.now();

    @Column(name = "model", length = 40)
    private String model;

    @Column(name = "regex_hit", nullable = false)
    private boolean regexHit;

    @Column(name = "answer_was_refusal", nullable = false)
    private boolean answerWasRefusal;

    @Column(name = "input_verdict", nullable = false, length = 16)
    private String inputVerdict;

    @Column(name = "input_label", length = 60)
    private String inputLabel;

    @Column(name = "input_score")
    private Double inputScore;

    @Type(JsonBinaryType.class)
    @Column(name = "input_signals", columnDefinition = "jsonb")
    private Map<String, Double> inputSignals;

    @Type(JsonBinaryType.class)
    @Column(name = "input_reasons", columnDefinition = "jsonb")
    private List<String> inputReasons;

    @Column(name = "input_latency_ms")
    private Integer inputLatencyMs;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_verdict", length = 16)
    private String outputVerdict;

    @Column(name = "output_label", length = 60)
    private String outputLabel;

    @Column(name = "output_score")
    private Double outputScore;

    @Type(JsonBinaryType.class)
    @Column(name = "output_signals", columnDefinition = "jsonb")
    private Map<String, Double> outputSignals;

    @Type(JsonBinaryType.class)
    @Column(name = "output_reasons", columnDefinition = "jsonb")
    private List<String> outputReasons;

    @Column(name = "output_latency_ms")
    private Integer outputLatencyMs;

    @Column(name = "output_tokens")
    private Integer outputTokens;
}
