package com.interviewme.security.jwk;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Drives the automatic 90-day rotation + 14-day overlap window described
 * in ADR-003.
 *
 * <p>Runs daily at 03:00 UTC and on demand from
 * {@code POST /api/admin/oauth2/keys/rotate}. Logic:
 * <ol>
 *   <li>If an ACTIVE key has been activated more than 90 days ago, generate
 *       a fresh ACTIVE key and demote the old one to PREVIOUS with
 *       {@code retired_at = now()}.</li>
 *   <li>Move PREVIOUS keys older than 14 days past their retirement to
 *       RETIRED — they drop out of JWKS at that point.</li>
 *   <li>Refresh {@link DatabaseJwkSource} so encoder and decoder pick up
 *       the new state immediately.</li>
 * </ol>
 *
 * <p>Idempotent: a second tick on the same day finds nothing to do.
 * Race-safe via the partial unique index on ACTIVE rows — a concurrent
 * rotation aborts with {@link DataIntegrityViolationException} which we
 * swallow and log.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class JwkRotationScheduler {

    private static final Duration ROTATION_INTERVAL = Duration.ofDays(90);
    private static final Duration OVERLAP_WINDOW = Duration.ofDays(14);

    private final OAuth2SigningKeyRepository repository;
    private final SigningKeyFactory signingKeyFactory;
    private final DatabaseJwkSource jwkSource;

    @Scheduled(cron = "0 0 3 * * *", zone = "UTC")
    public void scheduledTick() {
        try {
            tick();
        } catch (Exception e) {
            log.error("OAuth2 JWK rotation scheduler tick failed", e);
        }
    }

    /**
     * Public entrypoint for manual rotation triggered by the admin
     * controller. Runs the same sequence as the scheduler tick but always
     * forces a rotation regardless of age.
     */
    public RotationResult rotateNow() {
        return performRotation(true);
    }

    /**
     * Combined sweep: conditionally rotate, then prune retired-window keys.
     */
    public void tick() {
        performRotation(false);
        pruneRetiredKeys();
    }

    @Transactional
    public RotationResult performRotation(boolean force) {
        Optional<OAuth2SigningKey> activeOpt =
            repository.findFirstByStatus(OAuth2SigningKey.STATUS_ACTIVE);

        if (activeOpt.isEmpty()) {
            // Bootstrap should have created one — defensive: create now.
            OAuth2SigningKey created = signingKeyFactory.generateAndPersistActive();
            jwkSource.refresh();
            log.info("OAuth2 rotation found no ACTIVE key — created kid={}", created.getKid());
            return new RotationResult(created.getKid(), null, OffsetDateTime.now());
        }

        OAuth2SigningKey active = activeOpt.get();
        OffsetDateTime activatedAt = active.getActivatedAt() != null
            ? active.getActivatedAt() : active.getCreatedAt();
        boolean dueByAge = activatedAt != null
            && Duration.between(activatedAt, OffsetDateTime.now()).compareTo(ROTATION_INTERVAL) >= 0;

        if (!force && !dueByAge) {
            return new RotationResult(active.getKid(), null, null);
        }

        try {
            // Demote first so the partial unique index does not trip when
            // the new ACTIVE row is inserted.
            active.setStatus(OAuth2SigningKey.STATUS_PREVIOUS);
            active.setRetiredAt(OffsetDateTime.now());
            repository.save(active);
            repository.flush();

            OAuth2SigningKey newActive = signingKeyFactory.generateAndPersistActive();
            jwkSource.refresh();
            log.info("OAuth2 signing key rotated: previous={} new={}",
                active.getKid(), newActive.getKid());
            return new RotationResult(newActive.getKid(), active.getKid(), OffsetDateTime.now());
        } catch (DataIntegrityViolationException dive) {
            log.warn("OAuth2 rotation aborted — concurrent rotation already in flight: {}",
                dive.getMessage());
            return new RotationResult(active.getKid(), null, null);
        }
    }

    @Transactional
    public int pruneRetiredKeys() {
        OffsetDateTime cutoff = OffsetDateTime.now().minus(OVERLAP_WINDOW);
        List<OAuth2SigningKey> expired = repository.findByStatusAndRetiredAtBefore(
            OAuth2SigningKey.STATUS_PREVIOUS, cutoff);
        if (expired.isEmpty()) {
            return 0;
        }
        for (OAuth2SigningKey row : expired) {
            row.setStatus(OAuth2SigningKey.STATUS_RETIRED);
        }
        repository.saveAll(expired);
        jwkSource.refresh();
        log.info("OAuth2 signing key cleanup retired {} previous keys past 14-day overlap.",
            expired.size());
        return expired.size();
    }

    public record RotationResult(String newKid, String previousKid, OffsetDateTime rotatedAt) {}
}
