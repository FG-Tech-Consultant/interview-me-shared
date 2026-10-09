package com.interviewme.aichat.springai.model;

import org.springframework.retry.support.RetryTemplate;

/**
 * Spec 053 S-004 — the retry policy every Spring AI model on this branch uses: one attempt,
 * no back-off. Spring AI's default ({@code RetryUtils.DEFAULT_RETRY_TEMPLATE}) retries
 * transient errors up to 10 times with exponential back-off, which would hide provider
 * failures from {@code RoutingChatModel} and stall failover for minutes. Failover is the
 * router's job, so the models must fail fast.
 */
public final class NoRetry {

    /** maxAttempts = 1. */
    public static final RetryTemplate TEMPLATE = RetryTemplate.builder().maxAttempts(1).build();

    private NoRetry() {
    }
}
