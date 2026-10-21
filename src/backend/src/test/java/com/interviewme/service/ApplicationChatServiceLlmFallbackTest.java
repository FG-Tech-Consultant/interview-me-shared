package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.model.ChatSession;
import com.interviewme.aichat.model.ChatSessionStatus;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.aichat.service.ChatSessionTokenCapService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.dto.job.ApplicationChatRequest;
import com.interviewme.dto.job.ApplicationChatResponse;
import com.interviewme.linkedin.service.LinkedInPdfParserService;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

/**
 * Spec 038 / ADR-008 — verifies the {@code GRACEFUL_FALLBACK} contract on
 * {@link ApplicationChatService}. The applicant must see a degraded
 * {@link ApplicationChatResponse} with {@code source=DEGRADED_CHAT} on
 * LLM failure instead of a 5xx mid-application.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ApplicationChatService — Spec 038 GRACEFUL_FALLBACK contract")
class ApplicationChatServiceLlmFallbackTest {

    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private JobApplicationRepository applicationRepository;
    @Mock private ChatSessionRepository sessionRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private LlmRouterService llmRouter;
    @Mock private AiProperties aiProperties;
    @Mock private LinkedInPdfParserService linkedInPdfParser;
    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private LocaleResolverService localeResolver;
    @Mock private ChatSessionTokenCapService tokenCapService;
    /** impl/langfuse — observability off in unit tests (no-op, never null). */
    @org.mockito.Spy private com.interviewme.aichat.observability.LlmObservability observability =
        com.interviewme.aichat.observability.NoopLlmObservability.INSTANCE;

    @InjectMocks
    private ApplicationChatService service;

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
        when(localeResolver.resolve(eq(TENANT_ID), isNull(), any())).thenReturn("en");
    }

    @Test
    @DisplayName("returns DEGRADED_CHAT response when LLM unavailable")
    void returnsDegradedChat() {
        when(jobPostingRepository.findBySlugAndStatusAndDeletedAtIsNull("backend-engineer", JobPostingStatus.ACTIVE))
            .thenReturn(Optional.of(buildJob()));
        ChatSession session = buildSession();
        when(sessionRepository.save(any(ChatSession.class))).thenReturn(session);
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(anyLong(), any(), any())).thenReturn(0L);
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(anyLong()))
            .thenReturn(Collections.emptyList());
        when(applicationRepository.findByChatSessionToken(any(UUID.class))).thenReturn(Optional.empty());

        when(llmRouter.completeWithRequestAudited(eq(TENANT_ID), isNull(), eq("APPLICATION_CHAT"),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("proxy down"));

        ApplicationChatResponse response = service.chat("backend-engineer",
            new ApplicationChatRequest("Hi, I want to apply", null), null);

        assertThat(response.source()).isEqualTo(ApplicationChatResponse.Source.DEGRADED_CHAT);
        assertThat(response.message()).contains("temporarily unable");
        assertThat(response.applicationComplete()).isFalse();
        assertThat(response.phase()).isEqualTo("degraded");
        assertThat(response.summary()).isNull();
    }

    @Test
    @DisplayName("does NOT bubble LlmUnavailableException")
    void doesNotBubble() {
        when(jobPostingRepository.findBySlugAndStatusAndDeletedAtIsNull("backend-engineer", JobPostingStatus.ACTIVE))
            .thenReturn(Optional.of(buildJob()));
        when(sessionRepository.save(any(ChatSession.class))).thenReturn(buildSession());
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(anyLong(), any(), any())).thenReturn(0L);
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(anyLong()))
            .thenReturn(Collections.emptyList());
        when(applicationRepository.findByChatSessionToken(any(UUID.class))).thenReturn(Optional.empty());
        when(llmRouter.completeWithRequestAudited(anyLong(), isNull(), anyString(),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("any reason"));

        ApplicationChatResponse response = service.chat("backend-engineer",
            new ApplicationChatRequest("Hi", null));

        assertThat(response).isNotNull();
        assertThat(response.source()).isEqualTo(ApplicationChatResponse.Source.DEGRADED_CHAT);
    }
}
