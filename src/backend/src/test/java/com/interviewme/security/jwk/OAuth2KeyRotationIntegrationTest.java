package com.interviewme.security.jwk;

import org.junit.jupiter.api.Tag;
import com.interviewme.integration.AbstractIntegrationTest;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies the persisted OAuth2 signing-key lifecycle introduced by Wave
 * 22 / ADR-003: bootstrap, restart survival, rotation overlap, retired
 * cleanup, and AES-GCM correctness.
 */
@Tag("docker")
class OAuth2KeyRotationIntegrationTest extends AbstractIntegrationTest {

    @Autowired private OAuth2SigningKeyRepository repository;
    @Autowired private DatabaseJwkSource jwkSource;
    @Autowired private JwkRotationScheduler scheduler;
    @Autowired private SigningKeyFactory signingKeyFactory;
    @Autowired private KeyEnvelopeService envelopeService;

    @BeforeEach
    void ensureBootstrap() {
        // The Spring context start runs JwkBootstrapRunner already, but the
        // tests below assume a clean ACTIVE row each run. Promote first
        // available ACTIVE; if absent, generate.
        if (repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE).isEmpty()) {
            signingKeyFactory.generateAndPersistActive();
            jwkSource.refresh();
        }
    }

    @Test
    @Transactional
    void bootstrap_createsActiveRowWhenEmpty() {
        OAuth2SigningKey active = repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE)
            .orElseThrow();
        assertThat(active.getKid()).startsWith("v1-");
        assertThat(active.getAlgorithm()).isEqualTo("RS256");
        assertThat(active.getPublicKeyPem()).contains("BEGIN PUBLIC KEY");
        assertThat(active.getIv()).hasSize(12);
        assertThat(active.getAad()).isNotNull();
    }

    @Test
    @Transactional
    void restartSurvival_jwkSourceReadsExistingActive() {
        String kidBeforeRefresh = repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE)
            .orElseThrow().getKid();

        // Simulate a context refresh — DatabaseJwkSource reloads from DB
        // and must report the same kid (no fresh keypair generated).
        jwkSource.refresh();
        String cachedKid = jwkSource.cachedActiveKid().orElseThrow();

        assertThat(cachedKid).isEqualTo(kidBeforeRefresh);
    }

    @Test
    void rotationOverlap_oldKidIsPreviousNotRetired() {
        String beforeKid = repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE)
            .orElseThrow().getKid();

        JwkRotationScheduler.RotationResult result = scheduler.rotateNow();

        assertThat(result.newKid()).isNotEqualTo(beforeKid);
        assertThat(result.previousKid()).isEqualTo(beforeKid);

        OAuth2SigningKey demoted = repository.findByKid(beforeKid).orElseThrow();
        assertThat(demoted.getStatus()).isEqualTo(OAuth2SigningKey.STATUS_PREVIOUS);
        assertThat(demoted.getRetiredAt()).isNotNull();

        JWKSet set = jwkSource.currentSet();
        List<String> kids = set.getKeys().stream().map(JWK::getKeyID).toList();
        assertThat(kids).contains(beforeKid, result.newKid());
    }

    @Test
    void retiredCleanup_dropsKeysPast14DayWindow() {
        scheduler.rotateNow();
        OAuth2SigningKey previous = repository.findByStatusIn(
            List.of(OAuth2SigningKey.STATUS_PREVIOUS)).get(0);

        // Simulate the 14-day overlap having elapsed.
        previous.setRetiredAt(OffsetDateTime.now().minusDays(15));
        repository.saveAndFlush(previous);

        int retired = scheduler.pruneRetiredKeys();
        assertThat(retired).isGreaterThanOrEqualTo(1);

        OAuth2SigningKey reloaded = repository.findByKid(previous.getKid()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(OAuth2SigningKey.STATUS_RETIRED);

        JWKSet set = jwkSource.currentSet();
        assertThat(set.getKeys().stream().map(JWK::getKeyID).toList())
            .doesNotContain(previous.getKid());
    }

    @Test
    void aesGcm_envelopeRoundtripAndAadBinding() {
        byte[] plaintext = "very-secret-payload".getBytes();
        byte[] aad = "kid-bytes".getBytes();
        KeyEnvelopeService.Envelope env = envelopeService.wrap(plaintext, aad);

        assertThat(env.iv()).hasSize(12);
        // Auth tag (16 bytes) is appended to ciphertext by the JCE.
        assertThat(env.ciphertext().length).isGreaterThan(plaintext.length);

        byte[] back = envelopeService.unwrap(env.ciphertext(), env.iv(), aad);
        assertThat(new String(back)).isEqualTo("very-secret-payload");

        // Tampered AAD → integrity check fails.
        assertThatThrownBy(() -> envelopeService.unwrap(env.ciphertext(), env.iv(), "wrong".getBytes()))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aesGcm_wrongMasterKeyFailsToDecrypt() {
        OAuth2SigningKey active = repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE)
            .orElseThrow();
        // Same envelope but a different master key — must throw.
        KeyEnvelopeService different = new KeyEnvelopeService(
            "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBA=");
        different.init();

        assertThatThrownBy(() ->
            different.unwrap(active.getPrivateKeyEnvelope(), active.getIv(), active.getAad()))
            .isInstanceOf(IllegalStateException.class);
    }
}
