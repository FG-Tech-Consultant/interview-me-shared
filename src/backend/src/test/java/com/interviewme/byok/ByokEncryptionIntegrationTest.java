package com.interviewme.byok;

import org.junit.jupiter.api.Tag;
import com.interviewme.byok.dto.MaskedByokConfigResponse;
import com.interviewme.byok.dto.SaveByokRequest;
import com.interviewme.byok.model.UserLlmConfig;
import com.interviewme.byok.repository.UserLlmConfigRepository;
import com.interviewme.byok.service.DecryptedByokConfig;
import com.interviewme.byok.service.UserLlmConfigService;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.security.jwk.KeyEnvelopeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies the BYOK encryption-at-rest path: AES-256-GCM round-trip,
 * AAD binding to userId, cross-key isolation between OAuth2 and BYOK
 * master keys, idempotent save, and cascade-on-delete behavior.
 *
 * Spec 016 / ADR-004 / Wave 24.
 */
@Tag("docker")
class ByokEncryptionIntegrationTest extends AbstractIntegrationTest {

    @Autowired private UserLlmConfigService service;
    @Autowired private UserLlmConfigRepository repository;
    @Autowired @Qualifier("byokKeyEnvelopeService") private KeyEnvelopeService byokEnvelope;
    @Autowired @Qualifier("oauth2KeyEnvelopeService") private KeyEnvelopeService oauth2Envelope;

    private static final long USER_ID_A = 9001L;
    private static final long TENANT_A = 9100L;
    private static final long USER_ID_B = 9002L;

    @BeforeEach
    void cleanRows() {
        repository.deleteAll();
    }

    @Test
    @Transactional
    void bootstrap_emptyState_isQueryable() {
        Optional<MaskedByokConfigResponse> mine = service.getMaskedForUser(USER_ID_A, TENANT_A);
        assertThat(mine).isEmpty();
    }

    @Test
    @Transactional
    void saveAndRetrieve_roundTripsPlaintextThroughEnvelope() {
        String plaintextKey = "sk-test-INTEGRATION-MARKER-xyz";
        SaveByokRequest req = new SaveByokRequest("openai", "gpt-4o-mini", null, plaintextKey);
        service.saveOrUpdate(USER_ID_A, TENANT_A, req);

        UserLlmConfig row = repository.findByUserId(USER_ID_A).orElseThrow();
        // Ciphertext != plaintext bytes
        assertThat(new String(row.getEncryptedApiKey(), StandardCharsets.UTF_8))
            .isNotEqualTo(plaintextKey);
        // Length includes 16-byte GCM tag
        assertThat(row.getEncryptedApiKey().length).isGreaterThan(plaintextKey.length());
        // 12-byte IV
        assertThat(row.getIv()).hasSize(12);

        Optional<DecryptedByokConfig> resolved = service.resolveForCall(USER_ID_A, TENANT_A);
        assertThat(resolved).isPresent();
        assertThat(resolved.get().apiKey()).isEqualTo(plaintextKey);
        assertThat(resolved.get().provider()).isEqualTo("openai");
        assertThat(resolved.get().model()).isEqualTo("gpt-4o-mini");
    }

    @Test
    @Transactional
    void aadMismatch_failsToDecrypt() {
        SaveByokRequest req = new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-aad-marker");
        service.saveOrUpdate(USER_ID_A, TENANT_A, req);
        UserLlmConfig row = repository.findByUserId(USER_ID_A).orElseThrow();

        byte[] wrongAad = ("byok:" + USER_ID_B).getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() ->
            byokEnvelope.unwrap(row.getEncryptedApiKey(), row.getIv(), wrongAad))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Transactional
    void wrongMasterKey_failsToDecrypt() {
        SaveByokRequest req = new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-wrong-key");
        service.saveOrUpdate(USER_ID_A, TENANT_A, req);
        UserLlmConfig row = repository.findByUserId(USER_ID_A).orElseThrow();

        // Wrap a fresh KeyEnvelopeService with a *different* master key.
        KeyEnvelopeService stranger = new KeyEnvelopeService(
            "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCA=", "TEST_STRANGER");
        stranger.init();

        assertThatThrownBy(() ->
            stranger.unwrap(row.getEncryptedApiKey(), row.getIv(), row.getAad()))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Transactional
    void crossKeyIsolation_oauth2KeyCannotDecryptByokRow() {
        SaveByokRequest req = new SaveByokRequest("claude", "claude-3-5-sonnet-20240620", null, "sk-isolation-test");
        service.saveOrUpdate(USER_ID_A, TENANT_A, req);
        UserLlmConfig row = repository.findByUserId(USER_ID_A).orElseThrow();

        // The integration test uses distinct OAUTH2 + BYOK master keys (see
        // application-integration.properties). Trying to unwrap a BYOK
        // envelope with the OAuth2 envelope service must fail.
        assertThatThrownBy(() ->
            oauth2Envelope.unwrap(row.getEncryptedApiKey(), row.getIv(), row.getAad()))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Transactional
    void putThenPutPreservesKeyWhenApiKeyOmitted() {
        SaveByokRequest first = new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-original");
        service.saveOrUpdate(USER_ID_A, TENANT_A, first);
        UserLlmConfig before = repository.findByUserId(USER_ID_A).orElseThrow();
        byte[] originalCipher = before.getEncryptedApiKey().clone();
        byte[] originalIv = before.getIv().clone();

        // Update with apiKey omitted — model changes, key is preserved.
        SaveByokRequest second = new SaveByokRequest("openai", "gpt-4o", null, null);
        service.saveOrUpdate(USER_ID_A, TENANT_A, second);
        UserLlmConfig after = repository.findByUserId(USER_ID_A).orElseThrow();

        assertThat(after.getModel()).isEqualTo("gpt-4o");
        assertThat(after.getEncryptedApiKey()).isEqualTo(originalCipher);
        assertThat(after.getIv()).isEqualTo(originalIv);
    }

    @Test
    @Transactional
    void rotateKey_generatesFreshIvAndCiphertext() {
        SaveByokRequest first = new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-original");
        service.saveOrUpdate(USER_ID_A, TENANT_A, first);
        UserLlmConfig before = repository.findByUserId(USER_ID_A).orElseThrow();
        // Snapshot into local byte arrays since the row is a managed entity
        // that will be mutated in the second saveOrUpdate within the same Tx.
        byte[] originalCipher = before.getEncryptedApiKey().clone();
        byte[] originalIv = before.getIv().clone();

        SaveByokRequest second = new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-rotated");
        service.saveOrUpdate(USER_ID_A, TENANT_A, second);
        UserLlmConfig after = repository.findByUserId(USER_ID_A).orElseThrow();

        assertThat(after.getEncryptedApiKey()).isNotEqualTo(originalCipher);
        assertThat(after.getIv()).isNotEqualTo(originalIv);

        DecryptedByokConfig resolved = service.resolveForCall(USER_ID_A, TENANT_A).orElseThrow();
        assertThat(resolved.apiKey()).isEqualTo("sk-rotated");
    }

    @Test
    @Transactional
    void delete_removesEncryptedRow() {
        service.saveOrUpdate(USER_ID_A, TENANT_A, new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-bye"));
        assertThat(repository.findByUserId(USER_ID_A)).isPresent();

        service.delete(USER_ID_A, TENANT_A);
        assertThat(repository.findByUserId(USER_ID_A)).isEmpty();
    }

    @Test
    @Transactional
    void getMasked_neverReturnsKeyMaterial() {
        service.saveOrUpdate(USER_ID_A, TENANT_A, new SaveByokRequest("openai", "gpt-4o-mini", null, "sk-leak-marker"));
        MaskedByokConfigResponse masked = service.getMaskedForUser(USER_ID_A, TENANT_A).orElseThrow();
        // The masked DTO has no apiKey field at all — assert toString() doesn't carry the marker.
        assertThat(masked.toString()).doesNotContain("sk-leak-marker");
        assertThat(masked.hasApiKey()).isTrue();
        assertThat(masked.provider()).isEqualTo("openai");
    }
}
