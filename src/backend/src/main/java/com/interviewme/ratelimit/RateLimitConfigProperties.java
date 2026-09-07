package com.interviewme.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — runtime knobs for the
 * Bucket4j-backed rate-limit filter on the public chat / public-API
 * surface.
 *
 * <p>Keys (all under {@code interviewme.rate-limit.*}):
 * <ul>
 *   <li>{@code chatTokensPerMinute} — anonymous / unauthenticated cap (default 30)</li>
 *   <li>{@code chatTokensPerMinuteAuthed} — authenticated session cap (default 120)</li>
 *   <li>{@code enabled} — global kill-switch (default true)</li>
 *   <li>{@code redisFallback} — when true the filter expects a Redis
 *       proxy-manager bean (NOT shipped in v1; documents the cutover).
 *       Trigger to flip: 2nd app replica deploys OR a single tenant
 *       sustains &gt; 50 RPS for 10 minutes.</li>
 * </ul>
 *
 * <p>Per-tenant overrides come from {@link ApiRateLimitConfig} rows; if a
 * row is present its non-null fields beat these defaults. NULL columns
 * fall through to the property values here.
 */
@Component
@ConfigurationProperties(prefix = "interviewme.rate-limit")
public class RateLimitConfigProperties {

    private boolean enabled = true;
    private int chatTokensPerMinute = 30;
    private int chatTokensPerMinuteAuthed = 120;
    private boolean redisFallback = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getChatTokensPerMinute() {
        return chatTokensPerMinute;
    }

    public void setChatTokensPerMinute(int chatTokensPerMinute) {
        this.chatTokensPerMinute = chatTokensPerMinute;
    }

    public int getChatTokensPerMinuteAuthed() {
        return chatTokensPerMinuteAuthed;
    }

    public void setChatTokensPerMinuteAuthed(int chatTokensPerMinuteAuthed) {
        this.chatTokensPerMinuteAuthed = chatTokensPerMinuteAuthed;
    }

    public boolean isRedisFallback() {
        return redisFallback;
    }

    public void setRedisFallback(boolean redisFallback) {
        this.redisFallback = redisFallback;
    }
}
