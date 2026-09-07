package com.interviewme.security.jwk;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seeds the {@code oauth2_signing_key} table with a fresh RSA-2048 key on
 * first boot when no row has {@code status = 'ACTIVE'}.
 *
 * <p>Idempotent: if an ACTIVE key already exists (re-deploy, container
 * restart) the runner does nothing. After bootstrap it triggers a refresh
 * of {@link DatabaseJwkSource} so the encoder/decoder beans see the new
 * key without waiting for the 5-minute TTL.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class JwkBootstrapRunner implements ApplicationRunner {

    private final OAuth2SigningKeyRepository repository;
    private final SigningKeyFactory signingKeyFactory;
    private final DatabaseJwkSource jwkSource;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE).isPresent()) {
            log.debug("OAuth2 signing key bootstrap skipped — ACTIVE key already present.");
            jwkSource.refresh();
            return;
        }

        OAuth2SigningKey created = signingKeyFactory.generateAndPersistActive();
        log.info("OAuth2 signing key bootstrap created kid={} (RSA-2048, AES-256-GCM at rest).",
            created.getKid());
        jwkSource.refresh();
    }
}
