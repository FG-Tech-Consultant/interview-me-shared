package com.interviewme.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatSession;
import com.interviewme.aichat.model.ChatSessionStatus;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.model.CoinTransaction;
import com.interviewme.billing.model.FeatureType;
import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.model.Profile;
import com.interviewme.repository.JobExperienceRepository;
import com.interviewme.repository.ProfileRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Spec 038 / ADR-008 — verifies the {@code GRACEFUL_FALLBACK} contract on
 * {@link ChatService#processMessage(String, ChatRequest)} (the public
 * profile chat). The visitor must see a degraded {@link ChatResponse} with
 * {@code source=DEGRADED_CHAT} on LLM failure instead of bubbling 5xx —
 * brand-protection rule for the public profile surface.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ChatService — Spec 038 GRACEFUL_FALLBACK contract")
class ChatServiceLlmFallbackTest {

    @Mock private ChatSessionRepository sessionRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private ProfileRepository profileRepository;
    @Mock private JobExperienceRepository jobExperienceRepository;
    @Mock private RagService ragService;
    @Mock private LlmRouterService llmRouter;
    @Mock private FreeTierService freeTierService;
    @Mock private CoinWalletService coinWalletService;
    @Mock private BillingProperties billingProperties;
    @Mock private AiProperties aiProperties;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private VisitorService visitorService;
    @Mock private ObjectMapper objectMapper;
    @Mock private TenantSettingsService tenantSettingsService;

    @InjectMocks
    private ChatService service;

    private static final Long TENANT_ID = 100L;
    private static final Long PROFILE_ID = 10L;

    private Profile buildProfile() {
        Profile p = new Profile();
        p.setId(PROFILE_ID);
        p.setTenantId(TENANT_ID);
        p.setUserId(5L);
        p.setSlug("john-doe");
        p.setFullName("John Doe");
        p.setHeadline("Senior Developer");
        return p;
    }

    private ChatSession buildSession(UUID token) {
        ChatSession session = new ChatSession();
        session.setId(1L);
        session.setTenantId(TENANT_ID);
        session.setProfileId(PROFILE_ID);
        session.setSessionToken(token);
        session.setStatus(ChatSessionStatus.ACTIVE);
        session.setLastMessageAt(Instant.now());
        session.setMessageCount(0);
        return session;
    }

    private AiProperties.ChatConfig chatConfig() {
        AiProperties.ChatConfig cfg = new AiProperties.ChatConfig();
        cfg.setRateLimitPerMinute(5);
        cfg.setSessionExpiryHours(24);
        return cfg;
    }

    @Test
    @DisplayName("returns DEGRADED_CHAT response and refunds coins when LLM unavailable")
    void returnsDegradedChatAndRefundsCoins() {
        Profile profile = buildProfile();
        when(profileRepository.findBySlugAndDeletedAtIsNull("john-doe")).thenReturn(Optional.of(profile));

        UUID token = UUID.randomUUID();
        ChatSession session = buildSession(token);
        when(sessionRepository.findBySessionTokenAndStatus(token, ChatSessionStatus.ACTIVE))
            .thenReturn(Optional.of(session));
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(eq(1L), any(), any())).thenReturn(0L);

        // Free tier exhausted → coin spend
        when(freeTierService.tryConsumeFreeTier(TENANT_ID, FeatureType.CHAT_MESSAGE)).thenReturn(false);
        when(billingProperties.getCosts()).thenReturn(Map.of("CHAT_MESSAGE", 1));
        CoinTransaction coinTx = new CoinTransaction();
        coinTx.setId(999L);
        when(coinWalletService.spend(eq(TENANT_ID), eq(1), eq(RefType.CHAT_MESSAGE), anyString(), anyString()))
            .thenReturn(coinTx);

        // Saved messages — first user message gets id 100, the FAILED degraded
        // assistant message gets id 101.
        ChatMessage userMsg = new ChatMessage();
        userMsg.setId(100L);
        ChatMessage failedMsg = new ChatMessage();
        failedMsg.setId(101L);
        when(messageRepository.save(any(ChatMessage.class)))
            .thenReturn(userMsg)
            .thenReturn(failedMsg);

        when(ragService.retrieveContext(eq(TENANT_ID), anyString())).thenReturn("ctx");
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(1L))
            .thenReturn(Collections.emptyList());
        when(tenantSettingsService.getAiProvider(TENANT_ID)).thenReturn(Optional.empty());
        when(tenantSettingsService.getAiChatModel(TENANT_ID)).thenReturn(Optional.empty());

        when(llmRouter.completeWithRequestAudited(eq(TENANT_ID), eq(5L), eq("PROFILE_CHAT"),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("proxy down"));

        ChatRequest request = new ChatRequest("Hello", token, null);
        ChatResponse response = service.processMessage("john-doe", request);

        assertThat(response.source()).isEqualTo(ChatResponse.Source.DEGRADED_CHAT);
        assertThat(response.message()).contains("temporarily unable");
        assertThat(response.sessionToken()).isEqualTo(token);
        verify(coinWalletService).refund(TENANT_ID, 999L);
    }

    @Test
    @DisplayName("does NOT bubble LlmUnavailableException — public visitor never sees 5xx")
    void doesNotBubble() {
        Profile profile = buildProfile();
        when(profileRepository.findBySlugAndDeletedAtIsNull("john-doe")).thenReturn(Optional.of(profile));
        UUID token = UUID.randomUUID();
        ChatSession session = buildSession(token);
        when(sessionRepository.findBySessionTokenAndStatus(token, ChatSessionStatus.ACTIVE))
            .thenReturn(Optional.of(session));
        when(aiProperties.getChat()).thenReturn(chatConfig());
        when(messageRepository.countBySessionIdAndRoleAndCreatedAtAfter(eq(1L), any(), any())).thenReturn(0L);
        when(freeTierService.tryConsumeFreeTier(TENANT_ID, FeatureType.CHAT_MESSAGE)).thenReturn(true);

        ChatMessage saved = new ChatMessage();
        saved.setId(100L);
        when(messageRepository.save(any(ChatMessage.class))).thenReturn(saved);
        when(ragService.retrieveContext(eq(TENANT_ID), anyString())).thenReturn("ctx");
        when(messageRepository.findTop10BySessionIdOrderByCreatedAtDesc(1L))
            .thenReturn(Collections.emptyList());
        when(tenantSettingsService.getAiProvider(TENANT_ID)).thenReturn(Optional.empty());
        when(tenantSettingsService.getAiChatModel(TENANT_ID)).thenReturn(Optional.empty());

        when(llmRouter.completeWithRequestAudited(anyLong(), anyLong(), anyString(),
                isNull(), isNull(), anyString(), anyList()))
            .thenThrow(new LlmUnavailableException("any reason"));

        ChatResponse response = service.processMessage("john-doe", new ChatRequest("Hi", token, null));

        // Mere fact of returning is the contract.
        assertThat(response).isNotNull();
        assertThat(response.source()).isEqualTo(ChatResponse.Source.DEGRADED_CHAT);
    }
}
