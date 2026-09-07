package com.interviewme.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.telemetry.PromptHash;
import com.interviewme.model.AiPromptOverride;
import com.interviewme.model.AiPromptSlot;
import com.interviewme.repository.AiPromptOverrideRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Wave 35 / Spec 033 — resolves the active AI prompt for a (tenant, slot)
 * pair. Returns the tenant override when present, otherwise the platform
 * default from {@link AiPromptDefaults}.
 *
 * <p>Backed by a small Caffeine cache (60s TTL) keyed by {@code tenantId|slot}
 * to avoid hitting the DB on every chat token / job description generation.
 * The cache is invalidated on save/delete via the same service.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiPromptResolverService {

    private final AiPromptOverrideRepository repository;

    private final Cache<String, String> cache = Caffeine.newBuilder()
        .maximumSize(1_000)
        .expireAfterWrite(Duration.ofSeconds(60))
        .build();

    /** Cache key — internal helper for invalidation. */
    private static String key(Long tenantId, AiPromptSlot slot) {
        return tenantId + "|" + slot.name();
    }

    /**
     * Returns the active prompt for the (tenant, slot) pair — override if
     * present, default otherwise. Never null.
     */
    @Transactional(readOnly = true)
    public String resolve(Long tenantId, AiPromptSlot slot) {
        String cached = cache.getIfPresent(key(tenantId, slot));
        if (cached != null) return cached;
        String resolved = repository.findByTenantIdAndSlotId(tenantId, slot)
            .map(AiPromptOverride::getPromptText)
            .orElseGet(() -> AiPromptDefaults.defaultFor(slot));
        cache.put(key(tenantId, slot), resolved);
        return resolved;
    }

    /**
     * Spec 050 — the active prompt plus its content hash, for call sites that record
     * telemetry. The hash covers the resolved TEMPLATE, so a tenant override and the
     * platform default are distinguishable, and editing either shows up as a new
     * revision without anyone remembering to bump a version constant.
     */
    @Transactional(readOnly = true)
    public ResolvedPrompt resolveWithHash(Long tenantId, AiPromptSlot slot) {
        String text = resolve(tenantId, slot);
        return new ResolvedPrompt(text, PromptHash.of(text));
    }

    /** Active prompt text plus the {@code prompt_hash} identifying its revision. */
    public record ResolvedPrompt(String text, String hash) {}

    /**
     * Returns the override row (if any) for the (tenant, slot) pair. Used by
     * the admin UI to show which slots have been customized.
     */
    @Transactional(readOnly = true)
    public Optional<AiPromptOverride> findOverride(Long tenantId, AiPromptSlot slot) {
        return repository.findByTenantIdAndSlotId(tenantId, slot);
    }

    @Transactional(readOnly = true)
    public List<AiPromptOverride> listOverrides(Long tenantId) {
        return repository.findByTenantIdOrderBySlotId(tenantId);
    }

    /**
     * Saves (UPSERTs) an override for the tenant. Validates: non-empty
     * prompt, max length 4 KB, must contain the required tags for the slot.
     */
    @Transactional
    public AiPromptOverride saveOverride(Long tenantId, Long userId, AiPromptSlot slot, String promptText) {
        validate(slot, promptText);
        AiPromptOverride existing = repository.findByTenantIdAndSlotId(tenantId, slot).orElse(null);
        AiPromptOverride row;
        if (existing == null) {
            row = new AiPromptOverride();
            row.setTenantId(tenantId);
            row.setSlotId(slot);
        } else {
            row = existing;
        }
        row.setPromptText(promptText);
        row.setUpdatedBy(userId);
        AiPromptOverride saved = repository.save(row);
        cache.invalidate(key(tenantId, slot));
        log.info("ai_prompt_override saved tenant_id={} slot={} bytes={}", tenantId, slot, promptText.length());
        return saved;
    }

    @Transactional
    public void deleteOverride(Long tenantId, AiPromptSlot slot) {
        repository.deleteByTenantIdAndSlotId(tenantId, slot);
        cache.invalidate(key(tenantId, slot));
        log.info("ai_prompt_override deleted tenant_id={} slot={}", tenantId, slot);
    }

    static void validate(AiPromptSlot slot, String promptText) {
        if (promptText == null || promptText.isBlank()) {
            throw new IllegalArgumentException("prompt text cannot be empty");
        }
        if (promptText.length() > 32_768) {
            throw new IllegalArgumentException("prompt text exceeds max length of 32768 characters");
        }
        if (slot == AiPromptSlot.JOB_DESCRIPTION) {
            String[] required = { "[DESCRIPTION]", "[/DESCRIPTION]", "[REQUIREMENTS]", "[BENEFITS]" };
            for (String tag : required) {
                if (!promptText.contains(tag)) {
                    throw new IllegalArgumentException("JOB_DESCRIPTION prompt must contain " + tag);
                }
            }
        }
    }
}
