package com.interviewme.moderation.profanity;

import com.interviewme.moderation.profanity.model.ProfanityWhitelist;
import com.interviewme.moderation.profanity.repository.ProfanityWhitelistRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/**
 * Thin transactional wrapper around the platform-global profanity whitelist.
 * Per AGENTS.md the @Transactional boundary lives on the service, not the
 * controller; the admin controller delegates here for write paths.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProfanityWhitelistService {

    private final ProfanityWhitelistRepository repository;
    private final ProfanityChecker profanityChecker;

    @Transactional(readOnly = true)
    public Page<ProfanityWhitelist> list(Pageable pageable) {
        return repository.findAll(pageable);
    }

    @Transactional
    public ProfanityWhitelist add(String term, String reason, Long actorUserId) {
        String normalized = term == null ? "" : term.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("term is required");
        }
        if (normalized.length() > 64) {
            throw new IllegalArgumentException("term must be 64 chars or fewer");
        }
        ProfanityWhitelist entry = new ProfanityWhitelist();
        entry.setTerm(normalized);
        entry.setReason(reason);
        entry.setAddedByUserId(actorUserId);
        ProfanityWhitelist saved = repository.save(entry);
        // Synchronous flush so the next save call sees the override (AC-8).
        profanityChecker.flushWhitelistCache();
        log.info("profanity_whitelist_add actor_user_id={} term={} reason={}",
            actorUserId, normalized, reason);
        return saved;
    }

    @Transactional
    public void delete(Long id, Long actorUserId) {
        repository.findById(id).ifPresent(entry -> {
            repository.delete(entry);
            profanityChecker.flushWhitelistCache();
            log.info("profanity_whitelist_delete actor_user_id={} term={}",
                actorUserId, entry.getTerm());
        });
    }
}
