package com.interviewme.exception;

/**
 * Raised when a registration (or any future captcha-gated endpoint) is
 * submitted with a missing, expired, or rejected Cloudflare Turnstile token.
 *
 * <p>Mapped to HTTP 400 + {@code code: "CAPTCHA_INVALID"} in
 * {@link com.interviewme.config.GlobalExceptionHandler} so the frontend can
 * surface a translated message and reset the widget.
 *
 * <p>PM feedback 2026-05-06 item #6.
 */
public class CaptchaInvalidException extends RuntimeException {
    public CaptchaInvalidException(String message) {
        super(message);
    }
}
