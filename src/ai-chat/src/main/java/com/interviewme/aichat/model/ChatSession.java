package com.interviewme.aichat.model;

import io.hypersistence.utils.hibernate.type.json.JsonBinaryType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Type;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "chat_session")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class ChatSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    /**
     * Owner profile (PROFILE / VISITOR_PROFILE flows). NULL for JOB sessions.
     * Was overloaded to also hold job ids in v1.59.x; split out into
     * {@link #jobId} as of migration 20260507050103. Mutual exclusion is
     * enforced by ck_chat_session_kind_columns.
     */
    @Column(name = "profile_id")
    private Long profileId;

    /**
     * Job posting this chat session is anchored to (JOB sessions —
     * JobFitChatService, ApplicationChatService). NULL for PROFILE flows.
     * Mutual exclusion enforced by ck_chat_session_kind_columns.
     */
    @Column(name = "job_id")
    private Long jobId;

    /**
     * Discriminator: PROFILE | JOB | VISITOR_PROFILE. Pairs with
     * (profileId, jobId) per the CHECK constraint added by migration
     * 20260507050103. Stored as VARCHAR(20) rather than enum so older
     * services can read the column without a deploy lockstep.
     */
    @Column(name = "session_kind", nullable = false, length = 20)
    private String sessionKind = ChatSessionKind.PROFILE.name();

    @Column(name = "session_token", nullable = false, unique = true)
    private UUID sessionToken;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChatSessionStatus status = ChatSessionStatus.ACTIVE;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "last_message_at")
    private Instant lastMessageAt;

    @Column(name = "message_count", nullable = false)
    private int messageCount = 0;

    /**
     * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — running total of LLM
     * tokens this session has consumed since {@link #tokensWindowStart}.
     * Reset to 0 when the rolling 24h window has elapsed.
     */
    @Column(name = "tokens_consumed", nullable = false)
    private int tokensConsumed = 0;

    /**
     * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — per-session cap
     * override; null falls through to platform default
     * {@code interviewme.chat.session-token-cap}.
     */
    @Column(name = "tokens_cap")
    private Integer tokensCap;

    /**
     * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — start of the current
     * rolling token-cap window. When (now - start) &gt; window-hours,
     * the cap resets and a fresh window starts.
     */
    @Column(name = "tokens_window_start")
    private Instant tokensWindowStart;

    @Type(JsonBinaryType.class)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> metadata;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
        startedAt = Instant.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
