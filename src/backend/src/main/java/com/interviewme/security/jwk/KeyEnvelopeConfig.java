package com.interviewme.security.jwk;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Wires two {@link KeyEnvelopeService} beans, each backed by a distinct
 * AES-256-GCM master key. Per ADR-004, OAuth2 JWK private-key encryption
 * and BYOK user-API-key encryption use independent master keys so that a
 * compromise of one does not impact the other.
 *
 * <ul>
 *   <li>{@code oauth2KeyEnvelopeService} (@Primary) — backs the existing
 *       OAuth2 RSA private-key envelope storage. All call sites that
 *       inject {@code KeyEnvelopeService} without a qualifier resolve to
 *       this bean and continue to work without code changes.</li>
 *   <li>{@code byokKeyEnvelopeService} — used exclusively by the
 *       {@code byok} package to encrypt user-supplied LLM provider API
 *       keys. Inject with {@code @Qualifier("byokKeyEnvelopeService")}.</li>
 * </ul>
 *
 * Each bean fails fast at startup (via the service's {@code @PostConstruct})
 * if its corresponding env var ({@code OAUTH2_JWK_MASTER_KEY_B64} /
 * {@code LLM_BYOK_MASTER_KEY_B64}) is missing, malformed, or wrong-length.
 */
@Configuration
public class KeyEnvelopeConfig {

    @Bean(name = "oauth2KeyEnvelopeService")
    @Primary
    public KeyEnvelopeService oauth2KeyEnvelopeService(
            @Value("${OAUTH2_JWK_MASTER_KEY_B64:}") String key) {
        return new KeyEnvelopeService(key, "OAUTH2_JWK_MASTER_KEY_B64");
    }

    @Bean(name = "byokKeyEnvelopeService")
    public KeyEnvelopeService byokKeyEnvelopeService(
            @Value("${LLM_BYOK_MASTER_KEY_B64:}") String key) {
        return new KeyEnvelopeService(key, "LLM_BYOK_MASTER_KEY_B64");
    }
}
