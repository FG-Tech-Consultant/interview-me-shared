package com.interviewme.byok.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.byok.dto.MaskedByokConfigResponse;
import com.interviewme.byok.dto.SaveByokRequest;
import com.interviewme.byok.dto.TestConnectionResponse;
import com.interviewme.byok.model.UserLlmConfig;
import com.interviewme.byok.repository.UserLlmConfigRepository;
import com.interviewme.security.jwk.KeyEnvelopeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Per-user BYOK CRUD + envelope encryption + test-connection probe.
 * Encrypts the API key at rest using {@code byokKeyEnvelopeService} bean
 * (master key from {@code LLM_BYOK_MASTER_KEY_B64}, distinct from OAuth2
 * JWK key per ADR-004).
 *
 * <p>AAD construction = {@code ("byok:" + userId).getBytes(UTF-8)} binds
 * each ciphertext to its owning user — a malicious DBA cannot copy
 * user 17's encrypted_api_key into user 22's row (GCM auth tag mismatch
 * on read).
 */
@Service
@Slf4j
public class UserLlmConfigService {

    private final UserLlmConfigRepository repo;
    private final KeyEnvelopeService envelope;
    private final ByokLlmClientFactory clientFactory;
    private final ByokBaseUrlPolicy baseUrlPolicy;

    public UserLlmConfigService(
            UserLlmConfigRepository repo,
            @Qualifier("byokKeyEnvelopeService") KeyEnvelopeService envelope,
            ByokLlmClientFactory clientFactory,
            ByokBaseUrlPolicy baseUrlPolicy) {
        this.repo = repo;
        this.envelope = envelope;
        this.clientFactory = clientFactory;
        this.baseUrlPolicy = baseUrlPolicy;
    }

    /** Throws {@link ByokBaseUrlNotAllowedException} (HTTP 400) for a disallowed custom endpoint. */
    private String validatedBaseUrl(String provider, String customBaseUrl) {
        return "custom-openai".equals(provider) ? baseUrlPolicy.validate(customBaseUrl) : null;
    }

    private static byte[] aadFor(Long userId) {
        return ("byok:" + userId).getBytes(StandardCharsets.UTF_8);
    }

    @Transactional
    public MaskedByokConfigResponse saveOrUpdate(Long userId, Long tenantId, SaveByokRequest req) {
        String customBaseUrl = validatedBaseUrl(req.provider(), req.customBaseUrl());
        UserLlmConfig row = repo.findByUserId(userId).orElseGet(() -> {
            UserLlmConfig fresh = new UserLlmConfig();
            fresh.setUserId(userId);
            fresh.setTenantId(tenantId);
            return fresh;
        });

        // Defense in depth: row already exists for a different tenant?
        if (row.getId() != null && !tenantId.equals(row.getTenantId())) {
            log.warn("BYOK cross-tenant write blocked userId={} authTenantId={} rowTenantId={}",
                userId, tenantId, row.getTenantId());
            throw new org.springframework.security.access.AccessDeniedException(
                "BYOK config does not belong to your tenant");
        }

        row.setProvider(req.provider());
        row.setModel(req.model());
        row.setCustomBaseUrl(customBaseUrl);

        boolean updateKey = req.apiKey() != null && !req.apiKey().isBlank();
        if (updateKey) {
            byte[] aad = aadFor(userId);
            KeyEnvelopeService.Envelope env = envelope.wrap(
                req.apiKey().getBytes(StandardCharsets.UTF_8), aad);
            row.setEncryptedApiKey(env.ciphertext());
            row.setIv(env.iv());
            row.setAad(env.aad());
            // Reset stale test status on key rotation — must re-test.
            row.setLastTestStatus(null);
            row.setLastTestAt(null);
            row.setLastTestError(null);
        } else if (row.getId() == null) {
            // First write requires the key.
            throw new IllegalArgumentException("apiKey is required when creating a BYOK config");
        }

        UserLlmConfig saved = repo.save(row);
        log.info("BYOK config saved userId={} tenantId={} provider={} model={} keyRotated={}",
            userId, tenantId, saved.getProvider(), saved.getModel(), updateKey);
        return toMasked(saved);
    }

    @Transactional(readOnly = true)
    public Optional<MaskedByokConfigResponse> getMaskedForUser(Long userId, Long tenantId) {
        return repo.findByUserId(userId)
            .filter(c -> {
                if (!tenantId.equals(c.getTenantId())) {
                    log.warn("BYOK getMasked tenant mismatch userId={} authTenantId={} rowTenantId={}",
                        userId, tenantId, c.getTenantId());
                    return false;
                }
                return true;
            })
            .map(this::toMasked);
    }

    /**
     * Internal lookup used by routing. Returns {@code Optional.empty()} if
     * the user has no BYOK config OR (defense-in-depth) the row is for a
     * different tenant. Plaintext key lives only inside the returned
     * record for the duration of the caller's method.
     */
    @Transactional(readOnly = true)
    public Optional<DecryptedByokConfig> resolveForCall(Long userId, Long tenantId) {
        return repo.findByUserId(userId)
            .filter(c -> {
                if (!tenantId.equals(c.getTenantId())) {
                    log.warn("BYOK lookup tenant mismatch userId={} authTenantId={} rowTenantId={}",
                        userId, tenantId, c.getTenantId());
                    return false;
                }
                return true;
            })
            .map(c -> {
                byte[] plaintext = envelope.unwrap(c.getEncryptedApiKey(), c.getIv(), c.getAad());
                return new DecryptedByokConfig(
                    c.getProvider(),
                    c.getModel(),
                    c.getCustomBaseUrl(),
                    new String(plaintext, StandardCharsets.UTF_8));
            });
    }

    @Transactional
    public void delete(Long userId, Long tenantId) {
        repo.findByUserId(userId).ifPresent(c -> {
            if (assertTenant(c, tenantId)) {
                repo.delete(c);
                log.info("BYOK config deleted userId={} tenantId={}", userId, tenantId);
            }
        });
    }

    /**
     * Updates {@code last_test_status / last_test_at / last_test_error} after a routed call.
     * Own transaction so the status sticks when the caller is read-only or rolls back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordTestResult(Long userId, boolean ok, String errorCode) {
        repo.findByUserId(userId).ifPresent(c -> {
            c.setLastTestStatus(ok ? "OK" : "FAILED");
            c.setLastTestAt(Instant.now());
            c.setLastTestError(ok ? null : errorCode);
            repo.save(c);
        });
    }

    /**
     * Sends a 1-token completion via the supplied (provider, model, customBaseUrl,
     * apiKey) tuple. Never persists the key. Failure paths return mapped error codes.
     */
    public TestConnectionResponse testConnection(String provider, String model, String customBaseUrl, String apiKey) {
        String baseUrl = validatedBaseUrl(provider, customBaseUrl);
        try {
            LlmClient client = clientFactory.build(provider, model, baseUrl, apiKey);
            LlmRequest probe = new LlmRequest(
                "Reply with exactly: OK",
                List.of(new LlmChatMessage("user", "ping")),
                8,
                0.0,
                model
            );
            long start = System.currentTimeMillis();
            LlmResponse response = client.complete(probe);
            long latency = System.currentTimeMillis() - start;
            String sample = response.content() == null ? "" : response.content();
            if (sample.length() > 64) sample = sample.substring(0, 64);
            return TestConnectionResponse.success(latency, sample);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            return TestConnectionResponse.failure("INVALID_API_KEY");
        } catch (HttpClientErrorException.NotFound e) {
            return TestConnectionResponse.failure("MODEL_NOT_FOUND");
        } catch (HttpClientErrorException.TooManyRequests e) {
            return TestConnectionResponse.failure("RATE_LIMITED");
        } catch (HttpClientErrorException e) {
            return TestConnectionResponse.failure("PROVIDER_UNREACHABLE");
        } catch (RestClientException e) {
            return TestConnectionResponse.failure("PROVIDER_UNREACHABLE");
        } catch (IllegalArgumentException e) {
            return TestConnectionResponse.failure("INVALID_REQUEST");
        } catch (Exception e) {
            log.warn("BYOK test-connection failed provider={} model={} reason={}",
                provider, model, e.getClass().getSimpleName());
            return TestConnectionResponse.failure("UNKNOWN");
        }
    }

    private boolean assertTenant(UserLlmConfig c, Long tenantId) {
        if (!tenantId.equals(c.getTenantId())) {
            log.warn("BYOK tenant mismatch — denying. configTenantId={} authTenantId={}",
                c.getTenantId(), tenantId);
            throw new org.springframework.security.access.AccessDeniedException(
                "BYOK config does not belong to your tenant");
        }
        return true;
    }

    private MaskedByokConfigResponse toMasked(UserLlmConfig c) {
        return new MaskedByokConfigResponse(
            c.getProvider(),
            c.getModel(),
            c.getCustomBaseUrl(),
            c.getEncryptedApiKey() != null && c.getEncryptedApiKey().length > 0,
            c.getLastTestStatus(),
            c.getLastTestAt(),
            c.getLastTestError(),
            c.getUpdatedAt()
        );
    }
}
