package com.interviewme.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

/**
 * Wave 35 / Spec 033 — per-tenant override of an AI prompt slot.
 *
 * <p>Stored sparsely: only tenants who customize get a row. The
 * {@link com.interviewme.service.AiPromptResolverService} falls back to the
 * platform default when no row exists.
 *
 * <p>One row per (tenant_id, slot_id) — enforced by a unique constraint at
 * the DB level. Mutated via UPSERT on save (replace prompt text + bump
 * updated_at + updated_by).
 */
@Entity
@Table(name = "ai_prompt_override")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiPromptOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "slot_id", nullable = false, length = 40)
    private AiPromptSlot slotId;

    @Column(name = "prompt_text", nullable = false, columnDefinition = "TEXT")
    private String promptText;

    @Column(name = "updated_by", nullable = false)
    private Long updatedBy;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touchUpdatedAt() {
        updatedAt = OffsetDateTime.now();
    }
}
