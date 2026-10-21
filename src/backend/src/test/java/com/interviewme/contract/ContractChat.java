package com.interviewme.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.model.ChatSession;
import com.interviewme.aichat.model.ChatSessionStatus;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.aichat.service.LlmPricingService;
import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.dto.QuotaStatusResponse;
import com.interviewme.billing.model.CoinTransaction;
import com.interviewme.billing.model.FeatureType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.billing.service.FreeTierService;
import com.interviewme.model.Profile;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.service.ChatService;
import com.interviewme.service.TurnEvaluationService;
import com.interviewme.service.VisitorService;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 REQ-006 — the public profile chat ({@link ChatService}, byte-identical on every
 * branch) wired over in-memory collaborators and a given {@link ProfileChatEngine}, for
 * synthetic tenant 1 / profile slug {@code candidate-alpha}.
 *
 * <p>Billing is a mock the test inspects: the free tier is exhausted (every turn spends one
 * coin, transaction id {@link #COIN_TX_ID}) unless {@link #freeTier()} is called.
 *
 * <p>Byte-identical on every branch.
 */
public final class ContractChat {

    public static final long TENANT_ID = 1L;
    public static final long PROFILE_ID = 11L;
    public static final long OWNER_USER_ID = 21L;
    public static final long SESSION_ID = 31L;
    public static final long COIN_TX_ID = 999L;
    public static final String SLUG = "candidate-alpha";

    private final InMemoryChatMessages messages;
    private final CoinWalletService wallet = mock(CoinWalletService.class);
    private final FreeTierService freeTier = mock(FreeTierService.class);
    private final ChatService service;
    private final List<ChatSession> sessions = new ArrayList<>();

    public ContractChat(ProfileChatEngine engine, ProfileChatPromptAssembler assembler, InMemoryChatMessages messages) {
        this.messages = messages;

        Profile profile = new Profile();
        profile.setId(PROFILE_ID);
        profile.setTenantId(TENANT_ID);
        profile.setUserId(OWNER_USER_ID);
        profile.setSlug(SLUG);
        profile.setFullName(ContractInstructions.ALPHA.fullName());
        profile.setHeadline(ContractInstructions.ALPHA.headline());
        profile.setSummary(ContractInstructions.ALPHA.summary());
        profile.setLocation(ContractInstructions.ALPHA.location());
        profile.setLanguages(ContractInstructions.ALPHA.languages());
        ProfileRepository profiles = mock(ProfileRepository.class);
        when(profiles.findBySlugAndDeletedAtIsNull(SLUG)).thenReturn(Optional.of(profile));

        ChatSessionRepository sessionRepo = mock(ChatSessionRepository.class);
        when(sessionRepo.save(any(ChatSession.class))).thenAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(SESSION_ID);
                sessions.add(s);
            }
            return s;
        });
        when(sessionRepo.findBySessionTokenAndStatus(any(UUID.class), eq(ChatSessionStatus.ACTIVE))).thenAnswer(inv -> {
            UUID token = inv.getArgument(0);
            return sessions.stream().filter(s -> token.equals(s.getSessionToken())).findFirst();
        });

        when(freeTier.tryConsumeFreeTier(TENANT_ID, FeatureType.CHAT_MESSAGE)).thenReturn(false);
        when(freeTier.getQuotaStatus(anyLong(), any())).thenReturn(
                new QuotaStatusResponse("CHAT_MESSAGE", 50, 50, true, "2026-10"));
        CoinTransaction tx = new CoinTransaction();
        tx.setId(COIN_TX_ID);
        when(wallet.spend(anyLong(), anyInt(), any(), anyString(), anyString())).thenReturn(tx);

        AiProperties ai = new AiProperties();
        this.service = new ChatService(sessionRepo, messages.repository(), profiles, engine, assembler,
                freeTier, wallet, new BillingProperties(), ai, mock(ApplicationEventPublisher.class),
                mock(VisitorService.class), new ObjectMapper(), mock(TurnEvaluationService.class),
                new LlmPricingService(ai),
                // impl/langfuse — observability off: the contract pins behavior, not traces.
                com.interviewme.aichat.observability.NoopLlmObservability.INSTANCE);
    }

    /** Switches billing to "free tier available" (no coin spent, nothing to refund). */
    public ContractChat freeTier() {
        when(freeTier.tryConsumeFreeTier(TENANT_ID, FeatureType.CHAT_MESSAGE)).thenReturn(true);
        return this;
    }

    public ChatService service() {
        return service;
    }

    public CoinWalletService wallet() {
        return wallet;
    }

    public InMemoryChatMessages messages() {
        return messages;
    }

    /** One visitor turn on the visitor (non test-mode) path. */
    public ChatResponse send(String message, UUID sessionToken) {
        return service.processMessage(SLUG, new ChatRequest(message, sessionToken, null));
    }

    /** One test-mode turn (debug on) with Spec 045 guardrail toggles disabled. */
    public ChatResponse sendTestMode(String message, UUID sessionToken, List<String> disabledGuardrails) {
        return service.processMessage(SLUG, new ChatRequest(message, sessionToken, null, null, true, false,
                disabledGuardrails));
    }
}
