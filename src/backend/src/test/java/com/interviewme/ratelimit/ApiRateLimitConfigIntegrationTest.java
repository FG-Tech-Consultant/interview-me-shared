package com.interviewme.ratelimit;

import org.junit.jupiter.api.Tag;
import com.interviewme.integration.AbstractIntegrationTest;
import com.interviewme.model.Tenant;
import com.interviewme.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — Testcontainers Postgres
 * integration test for the per-tenant rate-limit override row + the
 * resolver lookup path.
 *
 * <p>Validates that:
 * <ul>
 *   <li>An override row persists and is retrievable by tenant id.</li>
 *   <li>{@link RateLimitBucketResolver#effectiveRpm} honors the
 *       override (Layer 2 requirement: per-tenant overrides for
 *       paying customers).</li>
 *   <li>Falling through to platform defaults works when no row exists.</li>
 * </ul>
 */
@Tag("docker")
class ApiRateLimitConfigIntegrationTest extends AbstractIntegrationTest {

    @Autowired private ApiRateLimitConfigRepository repository;
    @Autowired private RateLimitBucketResolver resolver;
    @Autowired private RateLimitConfigProperties properties;
    @Autowired private TenantRepository tenantRepository;

    private Long tenantOverridden;
    private Long tenantDefault;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        resolver.invalidateAll();

        Tenant a = new Tenant();
        a.setName("rl-overridden-" + System.nanoTime());
        tenantOverridden = tenantRepository.save(a).getId();

        Tenant b = new Tenant();
        b.setName("rl-default-" + System.nanoTime());
        tenantDefault = tenantRepository.save(b).getId();
    }

    @Test
    void overrideRow_persistsAndIsRetrievable() {
        ApiRateLimitConfig cfg = ApiRateLimitConfig.builder()
            .tenantId(tenantOverridden)
            .tokensPerMinute(600)
            .tokensPerMinuteAuthed(6000)
            .build();
        repository.save(cfg);

        assertThat(repository.findByTenantId(tenantOverridden)).isPresent();
    }

    @Test
    void effectiveRpm_returnsOverride_whenRowPresent() {
        repository.save(ApiRateLimitConfig.builder()
            .tenantId(tenantOverridden)
            .tokensPerMinute(600)
            .tokensPerMinuteAuthed(6000)
            .build());

        assertThat(resolver.effectiveRpm(tenantOverridden, false)).isEqualTo(600);
        assertThat(resolver.effectiveRpm(tenantOverridden, true)).isEqualTo(6000);
    }

    @Test
    void effectiveRpm_returnsDefaults_whenNoRow() {
        assertThat(resolver.effectiveRpm(tenantDefault, false))
            .isEqualTo(properties.getChatTokensPerMinute());
        assertThat(resolver.effectiveRpm(tenantDefault, true))
            .isEqualTo(properties.getChatTokensPerMinuteAuthed());
    }

    @Test
    void effectiveRpm_anonymous_alwaysUsesDefault() {
        assertThat(resolver.effectiveRpm(null, false))
            .isEqualTo(properties.getChatTokensPerMinute());
        assertThat(resolver.effectiveRpm(null, true))
            .isEqualTo(properties.getChatTokensPerMinuteAuthed());
    }

    @Test
    void invalidateTenant_picksUpFreshOverride() {
        // Build the bucket with default cfg.
        resolver.resolve(tenantOverridden, "1.1.1.1", false);

        // Now insert override and invalidate the tenant's cached buckets.
        repository.save(ApiRateLimitConfig.builder()
            .tenantId(tenantOverridden)
            .tokensPerMinute(600)
            .build());
        resolver.invalidateTenant(tenantOverridden);

        // Next resolve uses the new RPM.
        assertThat(resolver.effectiveRpm(tenantOverridden, false)).isEqualTo(600);
    }
}
