package com.interviewme.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * PM feedback 2026-05-06 item #6 — bot protection on registration.
 *
 * <p>Cloudflare Turnstile config. We chose Turnstile over reCAPTCHA because:
 * - free at high volume,
 * - no Google data-sharing (privacy-friendly),
 * - lighter widget, decent a11y.
 *
 * <p>Defaults to disabled in dev so smoke tests / local boot don't need a real
 * Turnstile token. Enabled in prod profile (see application-prod.yml).
 *
 * <p>The same {@code interviewme.security.captcha.*} config is reusable for
 * future gates on chat-init and leave-contact (PM feedback item #7).
 */
@Data
@Component
@ConfigurationProperties(prefix = "interviewme.security.captcha")
public class CaptchaProperties {

    /**
     * Master switch. When false, the verifier short-circuits to {@code true} so
     * dev profile + e2e + integration tests don't need a real Turnstile token.
     */
    private boolean enabled = false;

    /**
     * Provider identifier. Currently only {@code turnstile} is supported.
     * Reserved for future swap-in of alternatives without re-keying config.
     */
    private String provider = "turnstile";

    /**
     * Turnstile secret key (server-side). Read from TURNSTILE_SECRET env var.
     * Must NEVER be exposed to the frontend — that's the site key (public).
     */
    private String secret = "";

    /**
     * Cloudflare verify endpoint. Override only for testing.
     */
    private String verifyUrl = "https://challenges.cloudflare.com/turnstile/v0/siteverify";
}
