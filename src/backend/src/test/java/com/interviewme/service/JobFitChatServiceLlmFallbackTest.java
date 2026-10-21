package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.model.ChatSession;
import com.interviewme.aichat.model.ChatSessionStatus;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.aichat.service.ChatSessionTokenCapService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.byok.service.ByokAwareLlmRouter;
import com.interviewme.dto.job.JobFitChatRequest;
import com.interviewme.dto.job.JobFitChatResponse;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.JobPostingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

/**
 * Spec 038 / ADR-008 — verifies the {@code GRACEFUL_FALLBACK} contract on
 * {@link JobFitChatService}. The visitor / authenticated candidate must
 * see a {@link JobFitChatResponse.Source#DEGRADED_CHAT} response with a
 * static degraded message instead of a 5xx when the LLM is unavailable.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("JobFitChatService — Spec 038 GRACEFUL_FALLBACK contract")
class JobFitChatServiceLlmFallbackTest {

    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private ChatSessionRepository sessionRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private LlmRouterService llmRouter;
    @Mock private ByokAwareLlmRouter byokAwareRouter;
    @Mock private AiProperties aiProperties;
    @Mock private LocaleResolverService localeResolver;
    @Mock private ChatSessionTokenCapService tokenCapService;
    /** impl/langfuse — observability off in unit tests (no-op, never null). */
    @org.mockito.Spy private com.interviewme.aichat.observability.LlmObservability observability =
        com.interviewme.aichat.observability.NoopLlmObservability.INSTANCE;

    @InjectMocks
    private JobFitChatService service;

    private static final Long TENANT_ID = 100L;
    private static final Long JOB_ID = 50L;

    private JobPosting buildJob() {
        JobPosting job = new JobPosting();
        job.setId(JOB_ID);
        job.setTenantId(TENANT_ID);
        job.setSlug("backend-engineer");
        job.setTitle("Backend Engineer");
        job.setDescription("Build APIs.");
        job.setStatus(JobPostingStatus.ACTIVE);
        return job;
    }

    private ChatSession buildSession() {
        ChatSession session = new ChatSession();
        session.setId(7L);
        session.setTenantId(TENANT_ID);
        session.setJobId(JOB_ID);
        session.setSessionToken(UUID.randomUUID());
        session.setStatus(ChatSessionStatus.ACTIVE);
        session.setMessageCount(0);
        session.setLastMessageAt(Instant.now());
        return session;
    }

    private AiProperties.ChatConfig chatConfig() {
        AiProperties.ChatConfig cfg = new AiProperties.ChatConfig();
        cfg.setRateLimitPerMinute(5);
        cfg.setSessionExpiryHours(24);
        return cfg;
    }

    @BeforeEach
    void resolverDefaults() {
        when(localeResolver.resolve(eq(TENANT_ID), any(), any())).thenReturn("en");
    }

    @Test
    @DisplayName("public visitor chat returns DEGRADED_CHAT when LLM unavailable (no userId)")
    void publicVisitorReturnsDegradedChat() {
        when(jobPostingRepository.findActiveBySlugAcrossTenants("backend-engineer", JobPostingStatus.ACTIVE.name()))
            .thenReturn(Optional.of(buildJob()));
        ChatSession session = buildSession();
        when(sessionRepository.save(any(ChatSession.class))).thenReturn(session);
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(anyLong(), any(), any())).thenReturn(0L);
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(anyLong()))
            .thenReturn(Collections.emptyList());

        when(llmRouter.completeWithRequestAudited(eq(TENANT_ID), isNull(), eq("JOB_FIT_CHAT"),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("proxy down"));

        JobFitChatResponse response = service.chat("backend-engineer",
            new JobFitChatRequest("Hi, am I a fit?", null), null);

        assertThat(response.source()).isEqualTo(JobFitChatResponse.Source.DEGRADED_CHAT);
        assertThat(response.message()).contains("temporarily unable");
        assertThat(response.fitScore()).isNull();
        assertThat(response.sessionToken()).isNotNull();
    }

    @Test
    @DisplayName("authenticated chatForUser returns DEGRADED_CHAT when BYOK LLM unavailable")
    void authenticatedReturnsDegradedChat() {
        when(jobPostingRepository.findActiveBySlugAcrossTenants("backend-engineer", JobPostingStatus.ACTIVE.name()))
            .thenReturn(Optional.of(buildJob()));
        ChatSession session = buildSession();
        when(sessionRepository.save(any(ChatSession.class))).thenReturn(session);
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(anyLong(), any(), any())).thenReturn(0L);
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(anyLong()))
            .thenReturn(Collections.emptyList());

        when(byokAwareRouter.completeForUser(eq(42L), eq(TENANT_ID), eq("JOB_FIT_CHAT"),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("BYOK key revoked"));

        JobFitChatResponse response = service.chatForUser("backend-engineer",
            new JobFitChatRequest("Hi", null), 42L);

        assertThat(response.source()).isEqualTo(JobFitChatResponse.Source.DEGRADED_CHAT);
        assertThat(response.message()).contains("temporarily unable");
    }

    @Test
    @DisplayName("does NOT bubble — visitor never sees 5xx (brand protection)")
    void doesNotBubble() {
        when(jobPostingRepository.findActiveBySlugAcrossTenants("backend-engineer", JobPostingStatus.ACTIVE.name()))
            .thenReturn(Optional.of(buildJob()));
        when(sessionRepository.save(any(ChatSession.class))).thenReturn(buildSession());
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(anyLong(), any(), any())).thenReturn(0L);
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(anyLong()))
            .thenReturn(Collections.emptyList());
        when(llmRouter.completeWithRequestAudited(anyLong(), isNull(), anyString(),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("any reason"));

        JobFitChatResponse response = service.chat("backend-engineer",
            new JobFitChatRequest("Hi", null));

        // Mere fact of returning is the contract.
        assertThat(response).isNotNull();
        assertThat(response.source()).isEqualTo(JobFitChatResponse.Source.DEGRADED_CHAT);
    }
}
