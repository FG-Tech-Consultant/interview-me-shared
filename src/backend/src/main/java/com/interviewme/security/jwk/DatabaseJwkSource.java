package com.interviewme.security.jwk;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * {@link JWKSource} backed by the {@code oauth2_signing_key} table.
 *
 * <p>Loads ACTIVE + PREVIOUS rows, decrypts the private keys via
 * {@link KeyEnvelopeService}, and exposes them as a Nimbus {@link JWKSet}.
 * Refreshes lazily on a 5-minute TTL (no Spring scheduler needed —
 * suppliers are simpler than {@code @Scheduled}, see ADR-003 §implementation).
 *
 * <p>The signing-key picker ({@link #activeSigningKey()}) returns the
 * single ACTIVE row; the verification path goes through
 * {@link #get(JWKSelector, SecurityContext)} which Nimbus uses to look up
 * a key by its {@code kid} header — both ACTIVE and PREVIOUS keys match.
 */
@Component
@Slf4j
public class DatabaseJwkSource implements JWKSource<SecurityContext> {

    private static final Duration REFRESH_TTL = Duration.ofMinutes(5);

    private final OAuth2SigningKeyRepository repository;
    private final KeyEnvelopeService envelopeService;

    private volatile JWKSet cachedSet = new JWKSet(List.of());
    private volatile RSAKey cachedActive;
    private volatile Instant cacheLoadedAt = Instant.EPOCH;

    public DatabaseJwkSource(OAuth2SigningKeyRepository repository,
                             KeyEnvelopeService envelopeService) {
        this.repository = repository;
        this.envelopeService = envelopeService;
    }

    @Override
    public List<JWK> get(JWKSelector jwkSelector, SecurityContext context) throws KeySourceException {
        return jwkSelector.select(currentSet());
    }

    /**
     * Returns the JWKSet of ACTIVE + PREVIOUS keys. Used by the JWKS
     * controller and by the resource-server JWT decoder.
     */
    public JWKSet currentSet() {
        maybeRefresh();
        return cachedSet;
    }

    /**
     * Returns the ACTIVE key (private key included) for token signing.
     * Throws if no key has been bootstrapped yet.
     */
    public RSAKey activeSigningKey() {
        maybeRefresh();
        if (cachedActive == null) {
            // Force a non-cached load; bootstrap should have populated it.
            refresh();
        }
        if (cachedActive == null) {
            throw new IllegalStateException(
                "No ACTIVE OAuth2 signing key in oauth2_signing_key — bootstrap should have created one.");
        }
        return cachedActive;
    }

    /**
     * Forces a reload from the database. Called explicitly after a
     * rotation so the new ACTIVE kid is picked up immediately rather than
     * waiting for the 5-minute TTL.
     */
    @Transactional(readOnly = true)
    public synchronized void refresh() {
        List<OAuth2SigningKey> rows = repository.findByStatusIn(
            List.of(OAuth2SigningKey.STATUS_ACTIVE, OAuth2SigningKey.STATUS_PREVIOUS));

        List<JWK> jwks = new ArrayList<>(rows.size());
        RSAKey active = null;
        for (OAuth2SigningKey row : rows) {
            try {
                RSAKey jwk = toRsaKey(row);
                jwks.add(jwk);
                if (OAuth2SigningKey.STATUS_ACTIVE.equals(row.getStatus())) {
                    active = jwk;
                }
            } catch (Exception e) {
                log.error("Failed to materialize signing key kid={} — skipping", row.getKid(), e);
            }
        }

        this.cachedSet = new JWKSet(jwks);
        this.cachedActive = active;
        this.cacheLoadedAt = Instant.now();
    }

    private void maybeRefresh() {
        if (Duration.between(cacheLoadedAt, Instant.now()).compareTo(REFRESH_TTL) >= 0) {
            refresh();
        }
    }

    private RSAKey toRsaKey(OAuth2SigningKey row) throws Exception {
        RSAPublicKey publicKey = decodePublicKey(row.getPublicKeyPem());
        byte[] privateKeyDer = envelopeService.unwrap(
            row.getPrivateKeyEnvelope(), row.getIv(), row.getAad());
        PrivateKey privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(new PKCS8EncodedKeySpec(privateKeyDer));
        return new RSAKey.Builder(publicKey)
            .privateKey((RSAPrivateKey) privateKey)
            .keyID(row.getKid())
            .build();
    }

    private RSAPublicKey decodePublicKey(String pem) throws Exception {
        String stripped = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(stripped);
        return (RSAPublicKey) KeyFactory.getInstance("RSA")
            .generatePublic(new X509EncodedKeySpec(der));
    }

    /**
     * Convenience used by tests/diagnostics to introspect the cache state
     * without hitting the DB.
     */
    public Optional<String> cachedActiveKid() {
        return Optional.ofNullable(cachedActive).map(RSAKey::getKeyID);
    }
}
