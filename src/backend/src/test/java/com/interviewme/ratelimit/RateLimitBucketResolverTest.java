package com.interviewme.ratelimit;

import io.github.bucket4j.Bucket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 2) — unit coverage for the
 * Bucket4j cache resolver. Pure JUnit + Mockito, no Spring context.
 */
class RateLimitBucketResolverTest {

    private RateLimitConfigProperties props;
    private ApiRateLimitConfigRepository repo;
    private RateLimitBucketResolver resolver;

    @BeforeEach
    void setUp() {
        props = new RateLimitConfigProperties();
        props.setEnabled(true);
        props.setChatTokensPerMinute(30);
        props.setChatTokensPerMinuteAuthed(120);
        repo = mock(ApiRateLimitConfigRepository.class);
        resolver = new RateLimitBucketResolver(props, repo);
    }

    @Test
    void resolve_returnsCachedBucket_whenSameKey() {
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.empty());

        Bucket b1 = resolver.resolve(42L, "203.0.113.10", false);
        Bucket b2 = resolver.resolve(42L, "203.0.113.10", false);

        // Same key → identity-equal bucket (cached).
        assertThat(b1).isSameAs(b2);
    }

    @Test
    void resolve_returnsDistinctBucket_perIp() {
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.empty());

        Bucket b1 = resolver.resolve(42L, "1.1.1.1", false);
        Bucket b2 = resolver.resolve(42L, "2.2.2.2", false);

        assertThat(b1).isNotSameAs(b2);
    }

    @Test
    void resolve_returnsDistinctBucket_perAuthState() {
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.empty());

        Bucket anon = resolver.resolve(42L, "1.1.1.1", false);
        Bucket authed = resolver.resolve(42L, "1.1.1.1", true);

        assertThat(anon).isNotSameAs(authed);
    }

    @Test
    void effectiveRpm_fallsBackToDefaults_whenNoOverride() {
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.empty());

        assertThat(resolver.effectiveRpm(42L, false)).isEqualTo(30);
        assertThat(resolver.effectiveRpm(42L, true)).isEqualTo(120);
    }

    @Test
    void effectiveRpm_honorsTenantOverride() {
        ApiRateLimitConfig override = ApiRateLimitConfig.builder()
            .tenantId(42L)
            .tokensPerMinute(600)
            .tokensPerMinuteAuthed(6000)
            .build();
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.of(override));

        assertThat(resolver.effectiveRpm(42L, false)).isEqualTo(600);
        assertThat(resolver.effectiveRpm(42L, true)).isEqualTo(6000);
    }

    @Test
    void effectiveRpm_partialOverride_authedFallsThrough() {
        // tokens_per_minute_authed null → fall back to platform default.
        ApiRateLimitConfig override = ApiRateLimitConfig.builder()
            .tenantId(42L)
            .tokensPerMinute(600)
            .tokensPerMinuteAuthed(null)
            .build();
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.of(override));

        assertThat(resolver.effectiveRpm(42L, false)).isEqualTo(600);
        assertThat(resolver.effectiveRpm(42L, true)).isEqualTo(120);
    }

    @Test
    void effectiveRpm_anonymousIp_alwaysUsesDefault() {
        // No tenant — repo never consulted.
        assertThat(resolver.effectiveRpm(null, false)).isEqualTo(30);
        assertThat(resolver.effectiveRpm(null, true)).isEqualTo(120);
    }

    @Test
    void effectiveRpm_repoFailure_failsOpenToDefault() {
        when(repo.findByTenantId(eq(42L)))
            .thenThrow(new RuntimeException("db down"));

        assertThat(resolver.effectiveRpm(42L, false)).isEqualTo(30);
    }

    @Test
    void resolve_consumeUntilDrained() {
        // Clamp to a tiny bucket so we can actually drain it in a test.
        props.setChatTokensPerMinute(2);
        when(repo.findByTenantId(eq(42L))).thenReturn(Optional.empty());

        Bucket bucket = resolver.resolve(42L, "1.1.1.1", false);

        assertThat(bucket.tryConsume(1)).isTrue();
        assertThat(bucket.tryConsume(1)).isTrue();
        assertThat(bucket.tryConsume(1)).isFalse();
    }

    @Test
    void invalidateTenant_dropsOnlyMatchingKeys() {
        when(repo.findByTenantId(eq(1L))).thenReturn(Optional.empty());
        when(repo.findByTenantId(eq(2L))).thenReturn(Optional.empty());

        Bucket t1 = resolver.resolve(1L, "1.1.1.1", false);
        Bucket t2 = resolver.resolve(2L, "1.1.1.1", false);

        resolver.invalidateTenant(1L);

        // Tenant 1's bucket regenerates; tenant 2's stays the same.
        assertThat(resolver.resolve(1L, "1.1.1.1", false)).isNotSameAs(t1);
        assertThat(resolver.resolve(2L, "1.1.1.1", false)).isSameAs(t2);
    }
}
