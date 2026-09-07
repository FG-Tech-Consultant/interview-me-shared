package com.interviewme.consent;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Spec 040 — resolves the current legal-document versions from the
 * {@code policy_document} ledger (data-driven; the client never decides what
 * "current" is).
 */
@Service
@RequiredArgsConstructor
public class PolicyService {

    private final PolicyDocumentRepository policyDocumentRepository;

    /** Public view of one document's current state. */
    public record PolicyVersion(String type, int version, LocalDate effectiveFrom) {}

    /**
     * The version currently in force for a type. Falls back to {@code 1} if the
     * ledger has no row yet (pre-seed / fresh DB) so the gate never hard-fails.
     */
    @Transactional(readOnly = true)
    public int currentVersion(PolicyType type) {
        return policyDocumentRepository.findFirstByTypeOrderByVersionDesc(type)
            .map(PolicyDocument::getVersion)
            .orElse(1);
    }

    /** Whether a submitted version is the one currently in force. */
    @Transactional(readOnly = true)
    public boolean isCurrent(PolicyType type, int version) {
        return version == currentVersion(type);
    }

    /** Current version of every tracked document — one entry per type. */
    @Transactional(readOnly = true)
    public List<PolicyVersion> currentVersions() {
        List<PolicyVersion> out = new ArrayList<>();
        for (PolicyType type : PolicyType.values()) {
            out.add(policyDocumentRepository.findFirstByTypeOrderByVersionDesc(type)
                .map(d -> new PolicyVersion(type.name(), d.getVersion(), d.getEffectiveFrom()))
                .orElse(new PolicyVersion(type.name(), 1, null)));
        }
        return out;
    }
}
