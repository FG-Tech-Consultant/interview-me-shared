package com.interviewme.config.llmfake;

import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Spec 037 — reads {@code X-Test-Llm-Behavior} (and optional {@code X-Test-Llm-Slow-Ms})
 * headers and populates the per-request {@link FakeLlmHolder} thread-local.
 *
 * <p><b>Registration is gated</b> by {@code app.test.llm-fake.enabled=true}. In PROD
 * (default false) this filter is never constructed by Spring → header is silently
 * ignored, no log entry leaks the harness's existence to attackers (AC-10).
 *
 * <p>Thread-local clear discipline (AC-9): {@link FakeLlmHolder#clear()} runs in a
 * {@code finally} block so behavior cannot bleed across thread-pool worker reuse.
 */
@Component
@ConditionalOnProperty(name = "app.test.llm-fake.enabled", havingValue = "true")
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
@Slf4j
public class FakeLlmBehaviorFilter extends OncePerRequestFilter {

    static final String BEHAVIOR_HEADER = "X-Test-Llm-Behavior";
    static final String SLOW_MS_HEADER = "X-Test-Llm-Slow-Ms";
    static final long DEFAULT_SLOW_MS = 1500L;
    static final long MAX_SLOW_MS = 30_000L;

    public FakeLlmBehaviorFilter() {
        log.info("FakeLlmBehaviorFilter active — app.test.llm-fake.enabled=true. "
            + "Header {} will route to FakeLlmClient. PROD MUST default flag to false.",
            BEHAVIOR_HEADER);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String rawBehavior = request.getHeader(BEHAVIOR_HEADER);
        try {
            if (rawBehavior != null && !rawBehavior.isBlank()) {
                if (!FakeLlmBehavior.isKnown(rawBehavior)) {
                    log.warn("FAKE_LLM unknown_behavior received={} — falling back to OK", rawBehavior);
                }
                FakeLlmBehavior behavior = FakeLlmBehavior.fromHeader(rawBehavior);
                long slowMs = parseSlowMs(request.getHeader(SLOW_MS_HEADER));
                FakeLlmHolder.set(behavior, slowMs);
            }
            chain.doFilter(request, response);
        } finally {
            FakeLlmHolder.clear();
        }
    }

    private long parseSlowMs(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_SLOW_MS;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            if (parsed < 0L || parsed > MAX_SLOW_MS) {
                log.warn("FAKE_LLM slowMs out_of_range received={} clamping to [0, {}]",
                    parsed, MAX_SLOW_MS);
                return Math.max(0L, Math.min(MAX_SLOW_MS, parsed));
            }
            return parsed;
        } catch (NumberFormatException e) {
            log.warn("FAKE_LLM slowMs parse_failure received={} — using default {}",
                raw, DEFAULT_SLOW_MS);
            return DEFAULT_SLOW_MS;
        }
    }
}
