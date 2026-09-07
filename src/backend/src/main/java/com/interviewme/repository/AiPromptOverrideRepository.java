package com.interviewme.repository;

import com.interviewme.model.AiPromptOverride;
import com.interviewme.model.AiPromptSlot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Wave 35 / Spec 033 — repository for tenant-specific AI prompt overrides.
 */
public interface AiPromptOverrideRepository extends JpaRepository<AiPromptOverride, Long> {

    Optional<AiPromptOverride> findByTenantIdAndSlotId(Long tenantId, AiPromptSlot slotId);

    List<AiPromptOverride> findByTenantIdOrderBySlotId(Long tenantId);

    void deleteByTenantIdAndSlotId(Long tenantId, AiPromptSlot slotId);
}
