package com.interviewme.controller;

import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.exception.ChatQuotaExceededException;
import com.interviewme.aichat.exception.ChatRateLimitException;
import com.interviewme.aichat.exception.ChatSessionTokenCapExceededException;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.consent.PolicyService;
import com.interviewme.consent.PolicyType;
import com.interviewme.security.ChatOperatorGate;
import com.interviewme.service.ChatService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.concurrent.Executor;

@RestController
@RequestMapping("/api/public/chat")
@RequiredArgsConstructor
@Slf4j
public class PublicChatController {

    private final ChatService chatService;
    private final ConsentAuditService consentAuditService;
    private final PolicyService policyService;
    private final com.interviewme.service.VisitorContactService visitorContactService;
    /** Spec 055 Phase 0 — test-mode fields only for the slug owner. */
    private final ChatOperatorGate operatorGate;

    /** Spec 044 — virtual-thread executor holds the SSE connection while the
     *  (test-mode) streaming pipeline runs. Field-injected + qualified to avoid
     *  the taskExecutor/reindexExecutor ambiguity. */
    @Autowired
    @Qualifier("taskExecutor")
    private Executor streamExecutor;

    /** SSE stream lifetime cap (ms) — pipeline can run several LLM round-trips. */
    private static final long STREAM_TIMEOUT_MS = 120_000L;

    /** Spec 040 — the visitor accepts the current Terms/Privacy versions they saw. */
    public record ChatConsentRequest(
        @NotBlank String visitorToken,
        int termsVersion,
        int privacyVersion
    ) {}

    /** Echoes the current versions so a stale client can re-render before retrying. */
    public record ChatConsentResponse(boolean accepted, int termsVersion, int privacyVersion) {}

    /**
     * POST /api/public/chat/{slug}/consent — Spec 040 explicit consent gate.
     * Records ANON_CHAT consent at the moment the visitor clicks "Proceed",
     * stamping ip/user-agent/locale + the exact versions accepted. Rejects a
     * stale acceptance (submitted version != current) with 409 so the UI can
     * re-render the updated document.
     */
    @PostMapping("/{slug}/consent")
    public ResponseEntity<ChatConsentResponse> acceptConsent(
            @PathVariable String slug,
            @Valid @RequestBody ChatConsentRequest request,
            HttpServletRequest httpRequest) {

        int currentTerms = policyService.currentVersion(PolicyType.TERMS);
        int currentPrivacy = policyService.currentVersion(PolicyType.PRIVACY);

        if (request.termsVersion() != currentTerms || request.privacyVersion() != currentPrivacy) {
            log.info("Chat consent stale slug={} submittedT={} submittedP={} currentT={} currentP={}",
                slug, request.termsVersion(), request.privacyVersion(), currentTerms, currentPrivacy);
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ChatConsentResponse(false, currentTerms, currentPrivacy));
        }

        consentAuditService.recordExplicitAnonChatConsent(
            request.visitorToken(),
            null,
            resolveClientIp(httpRequest),
            httpRequest.getHeader("User-Agent"),
            httpRequest.getHeader(HttpHeaders.ACCEPT_LANGUAGE),
            "profile_chat:" + slug,
            currentTerms,
            currentPrivacy);

        return ResponseEntity.ok(new ChatConsentResponse(true, currentTerms, currentPrivacy));
    }

    /**
     * POST /api/public/chat/{slug}/messages — anonymous chat with the public
     * profile/company chatbot. The service owns the transaction boundary;
     * controller-level @Transactional would mask service-thrown 404/422 as
     * 500 via UnexpectedRollbackException (see AGENTS.md).
     *
     * <p>Spec 040 — consent is now EXPLICIT: the visitor must have accepted via
     * the in-chat gate before any message is processed. No prior acceptance →
     * 428 Precondition Required, and the UI re-shows the gate.
     */
    @PostMapping("/{slug}/messages")
    @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK, retryAfterSeconds = 10,
        rationale = "public profile chat; brand protection same as JobFit visitor chat")
    public ResponseEntity<ChatResponse> sendMessage(
            @PathVariable String slug,
            @Valid @RequestBody ChatRequest request,
            HttpServletRequest httpRequest) {

        if (!consentAuditService.hasAnonChatConsent(request.visitorToken())) {
            log.info("Chat message blocked (no consent) slug={}", slug);
            return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED).build();
        }

        log.info("Chat message received slug={} messageLength={}", slug,
                request.message() != null ? request.message().length() : 0);

        ChatResponse response = chatService.processMessage(slug, operatorGate.apply(slug, request));
        return ResponseEntity.ok(response);
    }

    /** Spec 048 — visitor leaves contact when chat can't process (or any time). */
    public record VisitorContactRequest(
        @NotBlank String visitorToken,
        @NotBlank @jakarta.validation.constraints.Size(max = 120) String name,
        @NotBlank @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(max = 254) String email,
        @jakarta.validation.constraints.Size(max = 120) String company,
        @jakarta.validation.constraints.Size(max = 2000) String message
    ) {}

    /**
     * POST /api/public/chat/{slug}/contact-request — Spec 048. Offered by the
     * chat UI when a message can't be processed (credits exhausted, provider
     * down): the visitor drops name+email so the profile owner can follow up.
     * Same consent gate as messaging, so it can't be used as a spam endpoint
     * without going through the in-chat consent flow first.
     */
    @PostMapping("/{slug}/contact-request")
    public ResponseEntity<Map<String, Object>> leaveContact(
            @PathVariable String slug,
            @Valid @RequestBody VisitorContactRequest request) {

        if (!consentAuditService.hasAnonChatConsent(request.visitorToken())) {
            log.info("Visitor contact blocked (no consent) slug={}", slug);
            return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED).build();
        }

        visitorContactService.leaveContact(slug, request.name().trim(), request.email().trim(),
            request.company(), request.message());
        return ResponseEntity.ok(Map.of("received", true));
    }

    /**
     * POST /api/public/chat/{slug}/messages/stream — Spec 044 test-mode streaming
     * variant. Emits one {@code stage} SSE event per completed RAG pipeline stage
     * (multiQuery, hyde, lexical, vector, rerank, graph, compression, llmAnswer),
     * then a terminal {@code message} event carrying the same fields as the
     * blocking {@link ChatResponse}, or an {@code error} event on failure.
     *
     * <p>Gated to test mode (requires {@code debug} or an explicit {@code ragStrategy}, and since
     * Spec 055 a JWT of the slug owner) so it never becomes an unauthenticated firehose; the visitor path stays on
     * the blocking endpoint above, byte-for-byte unchanged.
     */
    @PostMapping(value = "/{slug}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamMessage(
            @PathVariable String slug,
            @Valid @RequestBody ChatRequest submitted,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        // Spec 044 fix — the SSE bytes were being buffered by the nginx reverse
        // proxy (proxy_buffering on by default) and delivered in one shot at the
        // end, so the UI never updated live. `X-Accel-Buffering: no` tells nginx
        // to stream this specific response unbuffered; no-cache keeps intermediaries
        // (and Cloudflare) from holding it. Must be set before the first flush.
        httpResponse.setHeader("X-Accel-Buffering", "no");
        httpResponse.setHeader("Cache-Control", "no-cache, no-transform");

        // Spec 055 Phase 0 — evaluated on this thread (SecurityContext is thread-bound);
        // non-operators lose their test fields and therefore fall into not_test_mode.
        ChatRequest request = operatorGate.apply(slug, submitted);

        // Firehose guard — streaming is a test-mode-only surface (operator only).
        boolean testMode = request.debug()
                || (request.ragStrategy() != null && !request.ragStrategy().isBlank());
        if (!testMode) {
            return immediateError("not_test_mode", "streaming requires test mode");
        }

        // Same explicit-consent gate as the blocking endpoint (Spec 040).
        if (!consentAuditService.hasAnonChatConsent(request.visitorToken())) {
            log.info("Chat stream blocked (no consent) slug={}", slug);
            return immediateError("consent_required", "consent required");
        }

        log.info("Chat stream started slug={} messageLength={}", slug,
                request.message() != null ? request.message().length() : 0);

        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> emitter.complete());

        streamExecutor.execute(() -> {
            try {
                ChatResponse response = chatService.processMessageStreaming(slug, request, evt -> {
                    // A closed client throws here; RagTrace.fireStage swallows it so
                    // the pipeline still finishes + persists its audit.
                    try {
                        emitter.send(SseEmitter.event().name("stage").data(evt));
                    } catch (IOException io) {
                        throw new UncheckedIOException(io);
                    }
                });
                emitter.send(SseEmitter.event().name("message").data(response));
                emitter.complete();
            } catch (Exception ex) {
                // Spec 048 — typed error codes so the frontend can show a specific
                // i18n message (quota incident UX) instead of an opaque "stream
                // failed". The raw reason still goes only to the server log.
                String code = errorCodeFor(ex);
                log.warn("public_profile_chat stream failed slug={} code={} reason={}", slug, code, ex.getMessage());
                try {
                    emitter.send(SseEmitter.event().name("error")
                            .data(Map.of("code", code, "message", "stream failed")));
                } catch (IOException ignored) {
                    // client already gone
                }
                emitter.complete();
            }
        });
        return emitter;
    }

    /** Spec 048 — SSE error code taxonomy mirrored by the frontend i18n map. */
    private static String errorCodeFor(Exception ex) {
        if (ex instanceof ChatQuotaExceededException) return "quota_exhausted";
        if (ex instanceof ChatRateLimitException) return "rate_limited";
        if (ex instanceof ChatSessionTokenCapExceededException) return "rate_limited";
        if (ex instanceof LlmUnavailableException) return "llm_unavailable";
        return "stream_failed";
    }

    /** Emits a single {@code error} SSE event and completes immediately (guard failures). */
    private SseEmitter immediateError(String code, String message) {
        SseEmitter emitter = new SseEmitter(0L);
        try {
            emitter.send(SseEmitter.event().name("error").data(Map.of("code", code, "message", message)));
        } catch (IOException ignored) {
            // nothing to do
        }
        emitter.complete();
        return emitter;
    }

    /** XFF first hop (nginx in front), fallback remote addr — same pattern as AuthController. */
    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }
}
