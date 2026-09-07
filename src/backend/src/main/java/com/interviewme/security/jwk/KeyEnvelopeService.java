package com.interviewme.security.jwk;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/**
 * Wraps and unwraps secrets with AES-256-GCM. The master key is supplied by
 * the calling {@code @Configuration} (see {@code KeyEnvelopeConfig}) which
 * declares two beans — one for OAuth2 JWK private keys, one for BYOK user
 * provider API keys — each backed by a distinct env var per ADR-004.
 *
 * <p>Construction details (see NIST SP 800-38D):
 * <ul>
 *   <li>32-byte AES-256 key, base64 input from env. 44 base64 chars.</li>
 *   <li>12-byte IV per row, generated via {@link SecureRandom}. The IV is
 *       stored alongside the ciphertext (it is not secret).</li>
 *   <li>16-byte auth tag, appended to the ciphertext by the JCE GCM
 *       provider — Java returns {@code ciphertext || tag} from
 *       {@code doFinal()}. We persist that combined value as the envelope.</li>
 *   <li>Optional AAD = the row's binding bytes (kid for JWK, "byok:userId"
 *       for BYOK). Binds the envelope to its row so a malicious DBA cannot
 *       swap rows and ciphertexts. AAD is not secret either; it lives in
 *       the same row.</li>
 * </ul>
 *
 * <p>If the supplied master key is missing or invalid, the bean fails fast
 * at startup with a clear error pointing operators at the
 * {@code openssl rand -base64 32} command. The {@code envVarLabel} arg is
 * only used in error messages so operators know which env var to fix.
 */
@Slf4j
public class KeyEnvelopeService {

    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final int MASTER_KEY_LENGTH_BYTES = 32;

    private final String masterKeyBase64;
    private final String envVarLabel;
    private final SecureRandom secureRandom = new SecureRandom();
    private SecretKey masterKey;

    public KeyEnvelopeService(String masterKeyBase64, String envVarLabel) {
        this.masterKeyBase64 = masterKeyBase64;
        this.envVarLabel = envVarLabel;
    }

    /**
     * Backwards-compat constructor used by older tests that didn't pass a
     * label. Defaults the label to "OAUTH2_JWK_MASTER_KEY_B64" since that
     * was the only consumer historically.
     */
    public KeyEnvelopeService(String masterKeyBase64) {
        this(masterKeyBase64, "OAUTH2_JWK_MASTER_KEY_B64");
    }

    @PostConstruct
    public void init() {
        if (masterKeyBase64 == null || masterKeyBase64.isBlank()) {
            throw new IllegalStateException(
                envVarLabel + " environment variable is required. "
                    + "Generate with: openssl rand -base64 32");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(masterKeyBase64.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                envVarLabel + " is not valid base64. "
                    + "Generate with: openssl rand -base64 32", ex);
        }
        if (decoded.length != MASTER_KEY_LENGTH_BYTES) {
            throw new IllegalStateException(
                envVarLabel + " must decode to exactly 32 bytes (got "
                    + decoded.length + "). Generate with: openssl rand -base64 32");
        }
        this.masterKey = new SecretKeySpec(decoded, "AES");
        log.info("KeyEnvelopeService[{}] initialized — AES-256-GCM master key loaded.", envVarLabel);
    }

    /**
     * Encrypts {@code plaintext} with a freshly generated 12-byte IV and the
     * given AAD. Returns a holder of (ciphertext-with-tag, IV, AAD).
     */
    public Envelope wrap(byte[] plaintext, byte[] aad) {
        Objects.requireNonNull(plaintext, "plaintext");
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            if (aad != null) {
                cipher.updateAAD(aad);
            }
            byte[] ciphertext = cipher.doFinal(plaintext);
            return new Envelope(ciphertext, iv, aad);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to wrap secret with AES-GCM", e);
        }
    }

    public byte[] unwrap(byte[] ciphertextWithTag, byte[] iv, byte[] aad) {
        Objects.requireNonNull(ciphertextWithTag, "ciphertextWithTag");
        Objects.requireNonNull(iv, "iv");
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            if (aad != null) {
                cipher.updateAAD(aad);
            }
            return cipher.doFinal(ciphertextWithTag);
        } catch (Exception e) {
            throw new IllegalStateException(
                "Unable to unwrap secret — wrong master key, corrupted ciphertext, "
                    + "or tampered AAD?", e);
        }
    }

    public record Envelope(byte[] ciphertext, byte[] iv, byte[] aad) {}
}
