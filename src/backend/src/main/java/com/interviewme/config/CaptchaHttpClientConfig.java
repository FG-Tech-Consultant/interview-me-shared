package com.interviewme.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * Dedicated {@link RestTemplate} for the Cloudflare Turnstile siteverify call.
 *
 * <p>Tight timeouts: Turnstile is supposed to be fast, and we'd rather
 * fail-closed (reject the registration) than block the request thread.
 *
 * <p>PM feedback 2026-05-06 item #6.
 */
@Configuration
public class CaptchaHttpClientConfig {

    @Bean
    public RestTemplate captchaRestTemplate(RestTemplateBuilder builder) {
        return builder
                .setConnectTimeout(Duration.ofSeconds(3))
                .setReadTimeout(Duration.ofSeconds(5))
                .build();
    }
}
