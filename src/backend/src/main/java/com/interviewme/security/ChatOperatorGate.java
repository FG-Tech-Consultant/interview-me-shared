package com.interviewme.security;

import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Spec 055 Phase 0 — real operator gate for the public chat test mode.
 *
 * <p>{@code /api/public/chat/**} is {@code permitAll}, but the main security chain still runs
 * {@link JwtAuthenticationFilter}, so a valid bearer populates the {@code SecurityContext} there.
 * Test-mode fields ({@code debug}, {@code ragStrategy}, {@code disabledGuardrails},
 * {@code experimentalGuardrail}, retrieval toggles, {@code freshContext}) used to be honoured for
 * any anonymous caller. They are now honoured only when the caller is authenticated as a user of
 * the tenant that owns the slug; otherwise they are silently dropped and the request is answered
 * as a plain visitor message.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatOperatorGate {

    private final ProfileRepository profileRepository;

    /**
     * Owner's decision (2026-11-21): ?test_mode=true must work without login on DEV and PROD
     * (live demos). When true, every caller keeps the test-mode fields — including
     * disabledGuardrails / experimentalGuardrail. Set INTERVIEWME_CHAT_PUBLIC_TEST_MODE=false
     * and recreate the container to close it again.
     */
    @Value("${interviewme.chat.public-test-mode:false}")
    private boolean publicTestMode;

    public void setPublicTestMode(boolean publicTestMode) {
        this.publicTestMode = publicTestMode;
    }

    /** Returns the request to process: unchanged for the owner, test fields stripped for anyone else. */
    @Transactional(readOnly = true)
    public ChatRequest apply(String slug, ChatRequest request) {
        if (!request.hasTestFields()) {
            return request;
        }
        if (publicTestMode || isOperator(slug)) {
            return request;
        }
        log.info("Chat test-mode fields dropped for non-operator slug={}", slug);
        return request.visitorOnly();
    }

    boolean isOperator(String slug) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User user)) {
            return false;
        }
        if (user.getTenantId() == null) {
            return false;
        }
        return profileRepository.findTenantIdBySlugGlobally(slug)
                .map(owner -> Objects.equals(owner, user.getTenantId()))
                .orElse(false);
    }
}
