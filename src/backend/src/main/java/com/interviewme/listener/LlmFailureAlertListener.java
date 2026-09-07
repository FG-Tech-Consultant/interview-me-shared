package com.interviewme.listener;

import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.service.EmailNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spec 048 — turns provider failure events into admin email alerts.
 *
 * <p>Policy: quota (429) and auth (401/403) failures are severe — alert on first
 * occurrence. Everything else (5xx, timeouts) alerts only after
 * {@code failure-threshold} events for the same provider inside
 * {@code window-minutes}. Every alert respects a per-provider cooldown so a
 * sustained outage produces one email per {@code cooldown-minutes}, not a flood.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LlmFailureAlertListener {

    private final EmailNotificationService emailNotificationService;

    @Value("${alerts.llm.failure-threshold:3}")
    private int failureThreshold;

    @Value("${alerts.llm.window-minutes:5}")
    private long windowMinutes;

    @Value("${alerts.llm.cooldown-minutes:30}")
    private long cooldownMinutes;

    private final ConcurrentHashMap<String, Deque<Instant>> recentFailures = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> lastAlertPerProvider = new ConcurrentHashMap<>();

    @Async
    @EventListener
    public void onProviderFailure(LlmProviderFailureEvent event) {
        boolean severe = event.category() == LlmErrorCategory.RATE_LIMIT_QUOTA
            || event.category() == LlmErrorCategory.AUTH;

        int windowCount = recordAndCount(event.provider(), event.occurredAt());
        boolean thresholdHit = windowCount >= failureThreshold;

        if (!severe && !thresholdHit) {
            return;
        }
        if (inCooldown(event.provider(), event.occurredAt())) {
            log.debug("LLM failure alert suppressed by cooldown provider={} category={}",
                event.provider(), event.category());
            return;
        }
        lastAlertPerProvider.put(event.provider(), event.occurredAt());

        String reason = severe
            ? "severe failure (" + event.category() + ")"
            : windowCount + " failures in " + windowMinutes + "min";
        log.warn("LLM provider alert firing provider={} category={} reason={}",
            event.provider(), event.category(), reason);

        emailNotificationService.sendAdminAlert(
            "LLM provider failure — " + event.provider() + " (" + event.category() + ")",
            """
            LLM provider is failing.

            Provider: %s
            Model: %s
            Category: %s
            Trigger: %s
            Last error: %s
            All candidates exhausted for the request: %s

            Check the provider service (claude-proxy / codex-proxy / API status) and
            AI_ROUTING_* failover configuration.
            """.formatted(event.provider(), event.model(), event.category(), reason,
                truncate(event.errorMessage()), event.terminal()));
    }

    private int recordAndCount(String provider, Instant now) {
        Deque<Instant> deque = recentFailures.computeIfAbsent(provider, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(now);
            Instant cutoff = now.minus(Duration.ofMinutes(windowMinutes));
            while (!deque.isEmpty() && deque.peekFirst().isBefore(cutoff)) {
                deque.pollFirst();
            }
            return deque.size();
        }
    }

    private boolean inCooldown(String provider, Instant now) {
        Instant last = lastAlertPerProvider.get(provider);
        return last != null && Duration.between(last, now).toMinutes() < cooldownMinutes;
    }

    private static String truncate(String message) {
        if (message == null) return "(none)";
        return message.length() > 500 ? message.substring(0, 500) + "…" : message;
    }
}
