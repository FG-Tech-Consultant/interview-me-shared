package com.interviewme.security.jwk;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Generates fresh RSA-2048 keypairs, computes deterministic kids per
 * ADR-003 ({@code v1-yyyyMMdd-{8 lowercase hex of SHA256(public DER)}}),
 * envelope-encrypts the private key, and persists a new ACTIVE row.
 *
 * <p>Used by both {@link JwkBootstrapRunner} (first boot) and
 * {@link JwkRotationScheduler} (quarterly + manual rotation).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SigningKeyFactory {

    private static final int RSA_KEY_SIZE = 2048;
    private static final DateTimeFormatter KID_DATE_FMT =
        DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final OAuth2SigningKeyRepository repository;
    private final KeyEnvelopeService envelopeService;

    /**
     * Generates a new keypair, marks it ACTIVE, persists. Caller is
     * responsible for demoting any prior ACTIVE row to PREVIOUS in the
     * same transaction.
     */
    @Transactional
    public OAuth2SigningKey generateAndPersistActive() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(RSA_KEY_SIZE);
            KeyPair pair = generator.generateKeyPair();
            RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
            RSAPrivateKey privateKey = (RSAPrivateKey) pair.getPrivate();

            String kid = computeKid(publicKey);
            byte[] aad = kid.getBytes(StandardCharsets.UTF_8);
            KeyEnvelopeService.Envelope envelope =
                envelopeService.wrap(privateKey.getEncoded(), aad);

            OAuth2SigningKey row = new OAuth2SigningKey();
            row.setKid(kid);
            row.setAlgorithm("RS256");
            row.setPublicKeyPem(toPem(publicKey));
            row.setPrivateKeyEnvelope(envelope.ciphertext());
            row.setIv(envelope.iv());
            row.setAad(envelope.aad());
            row.setStatus(OAuth2SigningKey.STATUS_ACTIVE);
            row.setCreatedAt(OffsetDateTime.now());
            row.setActivatedAt(OffsetDateTime.now());
            return repository.save(row);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to generate OAuth2 signing key", e);
        }
    }

    private String computeKid(RSAPublicKey publicKey) throws Exception {
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        byte[] hash = sha256.digest(publicKey.getEncoded());
        String hex = HexFormat.of().formatHex(hash).substring(0, 8);
        return "v1-" + KID_DATE_FMT.format(OffsetDateTime.now().toInstant()) + "-" + hex;
    }

    private String toPem(RSAPublicKey publicKey) {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
            .encodeToString(publicKey.getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----\n";
    }
}
