package com.interviewme.config;

import com.interviewme.aichat.exception.ByokBudgetExceededException;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.billing.exception.DuplicateRefundException;
import com.interviewme.byok.service.ByokBaseUrlNotAllowedException;
import com.interviewme.billing.exception.InsufficientBalanceException;
import com.interviewme.billing.exception.WalletNotFoundException;
import com.interviewme.aichat.exception.ChatQuotaExceededException;
import com.interviewme.aichat.exception.ChatRateLimitException;
import com.interviewme.aichat.exception.ChatSessionTokenCapExceededException;
import com.interviewme.common.exception.*;
import com.interviewme.common.exception.PublicProfileNotFoundException;
import com.interviewme.exception.CaptchaInvalidException;
import com.interviewme.moderation.accessibility.InvalidContrastException;
import com.interviewme.moderation.profanity.ProfanityDetectedException;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.HandlerMapping;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationExceptions(MethodArgumentNotValidException ex) {
        Map<String, Object> response = new HashMap<>();
        Map<String, String> fieldErrors = new HashMap<>();

        ex.getBindingResult().getAllErrors().forEach(error -> {
            String fieldName = ((FieldError) error).getField();
            String errorMessage = error.getDefaultMessage();
            fieldErrors.put(fieldName, errorMessage);
        });

        // Wave 31 — surface AC-5 problem-details code for 2000-char seed_context cap.
        // The @Size(max=2000, message="context_too_long") on AiJobDescriptionRequest
        // bubbles up as a field-level error; promote it to a top-level `code` so
        // clients can branch on it without parsing fieldErrors.
        if ("context_too_long".equals(fieldErrors.get("seedContext"))) {
            response.put("timestamp", OffsetDateTime.now().toString());
            response.put("status", HttpStatus.BAD_REQUEST.value());
            response.put("error", "Bad Request");
            response.put("code", "context_too_long");
            response.put("limit", 2000);
            response.put("message", "Seed context exceeds the 2000-character limit");
            response.put("fieldErrors", fieldErrors);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .header("Content-Type", "application/problem+json")
                .body(response);
        }

        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("message", "Validation failed");
        response.put("fieldErrors", fieldErrors);

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(ByokBaseUrlNotAllowedException.class)
    public ResponseEntity<Map<String, Object>> handleByokBaseUrlNotAllowed(ByokBaseUrlNotAllowedException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("code", "BYOK_BASE_URL_NOT_ALLOWED");
        response.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgumentException(IllegalArgumentException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.CONFLICT.value());
        response.put("error", "Conflict");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler({BadCredentialsException.class, UsernameNotFoundException.class})
    public ResponseEntity<Map<String, Object>> handleAuthenticationException(Exception ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.UNAUTHORIZED.value());
        response.put("error", "Unauthorized");
        response.put("message", "Invalid email or password");

        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDeniedException(AccessDeniedException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.FORBIDDEN.value());
        response.put("error", "Forbidden");
        response.put("message", "Access denied");

        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
    }

    @ExceptionHandler(ProfileNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleProfileNotFoundException(ProfileNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(SkillNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleSkillNotFoundException(SkillNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(DuplicateProfileException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateProfileException(DuplicateProfileException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.CONFLICT.value());
        response.put("error", "Conflict");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler(DuplicateSkillException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateSkillException(DuplicateSkillException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.CONFLICT.value());
        response.put("error", "Conflict");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler(OptimisticLockException.class)
    public ResponseEntity<Map<String, Object>> handleOptimisticLockException(OptimisticLockException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.CONFLICT.value());
        response.put("error", "Conflict");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<Map<String, Object>> handleValidationException(ValidationException ex) {
        Map<String, Object> response = new HashMap<>();
        Map<String, String> fieldErrors = new HashMap<>();
        fieldErrors.put(ex.getField(), ex.getMessage());

        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("message", "Validation failed");
        response.put("fieldErrors", fieldErrors);

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(ProjectNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleProjectNotFoundException(ProjectNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(PackageNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handlePackageNotFoundException(PackageNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(StoryNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleStoryNotFoundException(StoryNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(InsufficientBalanceException.class)
    public ResponseEntity<Map<String, Object>> handleInsufficientBalanceException(InsufficientBalanceException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 402);
        response.put("error", "Payment Required");
        response.put("message", ex.getMessage());
        response.put("required", ex.getRequired());
        response.put("available", ex.getAvailable());

        return ResponseEntity.status(402).body(response);
    }

    @ExceptionHandler(DuplicateRefundException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateRefundException(DuplicateRefundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.CONFLICT.value());
        response.put("error", "Conflict");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler(PublicProfileNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handlePublicProfileNotFoundException(PublicProfileNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(WalletNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleWalletNotFoundException(WalletNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(AnalysisNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleAnalysisNotFoundException(AnalysisNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(InvalidPdfException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidPdfException(InvalidPdfException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(SectionNotApplicableException.class)
    public ResponseEntity<Map<String, Object>> handleSectionNotApplicableException(SectionNotApplicableException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(AnalysisNotCompletedException.class)
    public ResponseEntity<Map<String, Object>> handleAnalysisNotCompletedException(AnalysisNotCompletedException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 413);
        response.put("error", "Payload Too Large");
        response.put("message", "File exceeds maximum size of 10MB");

        return ResponseEntity.status(413).body(response);
    }

    @ExceptionHandler(ChatQuotaExceededException.class)
    public ResponseEntity<Map<String, Object>> handleChatQuotaExceededException(ChatQuotaExceededException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 402);
        response.put("error", "Payment Required");
        response.put("code", "CHAT_QUOTA_EXCEEDED");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(402).body(response);
    }

    @ExceptionHandler(ChatRateLimitException.class)
    public ResponseEntity<Map<String, Object>> handleChatRateLimitException(ChatRateLimitException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 429);
        response.put("error", "Too Many Requests");
        response.put("code", "RATE_LIMITED");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(429)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(response);
    }

    /**
     * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — per-session token-cap
     * exceeded. Distinct {@code code} from the per-minute RPM cap so
     * the frontend can render a "come back later" hint vs. "slow down".
     */
    @ExceptionHandler(ChatSessionTokenCapExceededException.class)
    public ResponseEntity<Map<String, Object>> handleChatSessionTokenCapExceededException(
            ChatSessionTokenCapExceededException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 429);
        response.put("error", "Too Many Requests");
        response.put("code", "chat_token_cap_exceeded");
        response.put("message", ex.getMessage());
        response.put("tokensConsumed", ex.getTokensConsumed());
        response.put("tokensCap", ex.getTokensCap());
        response.put("retryAfter", ex.getRetryAfterSeconds());

        return ResponseEntity.status(429)
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
                .body(response);
    }

    /**
     * Wave 39 — BYOK monthly token budget exceeded. Mapped to HTTP 429 so
     * the frontend can surface a clean "you've hit your monthly cap" banner
     * without bouncing the user to the login page.
     */
    @ExceptionHandler(ByokBudgetExceededException.class)
    public ResponseEntity<Map<String, Object>> handleByokBudgetExceededException(ByokBudgetExceededException ex) {
        log.info("byok_budget_exceeded used={} cap={}", ex.getUsed(), ex.getMonthlyCap());
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 429);
        response.put("error", "BYOK_BUDGET_EXCEEDED");
        response.put("code", "BYOK_BUDGET_EXCEEDED");
        response.put("message", ex.getMessage());
        response.put("monthlyCap", ex.getMonthlyCap());
        response.put("used", ex.getUsed());
        return ResponseEntity.status(429).body(response);
    }

    /**
     * Spec 038 Phase 1 — default {@code Retry-After} window in seconds for
     * {@code BUBBLE_503} responses when the matched controller method does
     * not pin a per-endpoint override via {@code @LlmResilience(retryAfterSeconds=…)}.
     * Per-endpoint tiering (chat 10s / default 30s / exports 60s) lands in
     * Phase 2/3 alongside the per-endpoint annotation.
     */
    @Value("${app.llm-resilience.retry-after-seconds:30}")
    private int defaultRetryAfterSeconds;

    /**
     * Spec 038 Phase 1 — 503 response with {@code Retry-After: <seconds>}
     * header (RFC 9110 §10.2.3 integer form) plus a {@code retryAfter} body
     * field so SDK / MCP clients that can't read headers from middleware
     * still get the value. Body shape matches Plan §3.3.
     *
     * <p>WARN-on-leak: when the matched {@code HandlerMethod} carries
     * {@link LlmResilience}{@code (mode = GRACEFUL_FALLBACK)}, the controller
     * (or its service) was supposed to catch {@code LlmUnavailableException}
     * and return a degraded 200. Reaching this handler is therefore a bug; we
     * still return 503 (don't silently swallow), but emit a WARN naming the
     * endpoint so observability surfaces the leak.</p>
     */
    @ExceptionHandler(LlmUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleLlmUnavailableException(
            LlmUnavailableException ex,
            HttpServletRequest request) {
        int retryAfter = resolveRetryAfter(request);
        LlmResilience marker = resolveLlmResilience(request);
        if (marker != null && marker.value() == LlmResilienceMode.GRACEFUL_FALLBACK) {
            log.warn("graceful endpoint leaked LlmUnavailableException to handler "
                            + "— bug in controller's fallback logic. Endpoint: {} {}",
                    request.getMethod(), request.getRequestURI());
        } else {
            log.error("LLM service unavailable: {}", ex.getMessage());
        }
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", 503);
        response.put("error", "Service Unavailable");
        response.put("code", "LLM_UNAVAILABLE");
        response.put("message", "AI service temporarily unavailable");
        response.put("retryAfter", retryAfter);

        return ResponseEntity.status(503)
                .header("Retry-After", String.valueOf(retryAfter))
                .body(response);
    }

    private int resolveRetryAfter(HttpServletRequest request) {
        LlmResilience marker = resolveLlmResilience(request);
        if (marker != null && marker.retryAfterSeconds() > 0) {
            return marker.retryAfterSeconds();
        }
        return defaultRetryAfterSeconds > 0 ? defaultRetryAfterSeconds : 30;
    }

    private LlmResilience resolveLlmResilience(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object handler = request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
        if (handler instanceof HandlerMethod hm) {
            return AnnotationUtils.findAnnotation(hm.getMethod(), LlmResilience.class);
        }
        return null;
    }

    /**
     * JPA-thrown {@link EntityNotFoundException} from any controller that
     * doesn't catch it itself (legacy public controllers under
     * {@code /api/public/**} now rely on this — the previous in-controller
     * try/catch combined with {@code @Transactional} caused
     * {@code UnexpectedRollbackException} → 500. See AGENTS.md
     * "@Transactional boundary" rule.) Returns 404 without leaking the JPA
     * stack frame.
     */
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleEntityNotFoundException(EntityNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.NOT_FOUND.value());
        response.put("error", "Not Found");
        response.put("message", ex.getMessage());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(ProfanityDetectedException.class)
    public ResponseEntity<Map<String, Object>> handleProfanityDetectedException(ProfanityDetectedException ex) {
        log.info("profanity_rejected field={} detected_count={}", ex.getField(), ex.getDetectedTerms().size());
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("code", "PROFANITY_DETECTED");
        response.put("message", "Your input contains words flagged as offensive. Please rephrase.");
        response.put("field", ex.getField());
        response.put("detectedTerms", ex.getDetectedTerms());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    /**
     * PM feedback 2026-05-06 #6 — Cloudflare Turnstile rejected (or missing).
     * Returns 400 with {@code code: "CAPTCHA_INVALID"} so the frontend can
     * surface a translated error and reset the widget.
     */
    @ExceptionHandler(CaptchaInvalidException.class)
    public ResponseEntity<Map<String, Object>> handleCaptchaInvalidException(CaptchaInvalidException ex) {
        log.info("captcha_invalid message={}", ex.getMessage());
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("code", "CAPTCHA_INVALID");
        response.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(InvalidContrastException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidContrastException(InvalidContrastException ex) {
        log.debug("contrast_rejected actual={} minimum={}", ex.getActualRatio(), ex.getMinimumRatio());
        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.BAD_REQUEST.value());
        response.put("error", "Bad Request");
        response.put("code", "INSUFFICIENT_CONTRAST");
        response.put("message", String.format(
            "Brand color must meet WCAG AA contrast (>= %.1f:1) against white. Got %.2f:1.",
            ex.getMinimumRatio(), ex.getActualRatio()));
        response.put("actualRatio", ex.getActualRatio());
        response.put("minimumRatio", ex.getMinimumRatio());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGenericException(Exception ex) {
        log.error("Unexpected error occurred", ex);

        Map<String, Object> response = new HashMap<>();
        response.put("timestamp", OffsetDateTime.now().toString());
        response.put("status", HttpStatus.INTERNAL_SERVER_ERROR.value());
        response.put("error", "Internal Server Error");
        response.put("message", "An unexpected error occurred");

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
    }
}
