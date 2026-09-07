package com.interviewme.billing.service;

import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.dto.QuotaStatusResponse;
import com.interviewme.billing.model.FeatureType;
import com.interviewme.billing.model.FreeTierUsage;
import com.interviewme.billing.repository.FreeTierUsageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Service
@RequiredArgsConstructor
@Slf4j
public class FreeTierService {

    private final FreeTierUsageRepository usageRepository;
    private final BillingProperties billingProperties;

    private static final DateTimeFormatter YEAR_MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM");

    @Transactional(readOnly = true)
    public QuotaStatusResponse getQuotaStatus(Long tenantId, FeatureType featureType) {
        String yearMonth = getCurrentYearMonth();
        int limit = getQuotaLimit(featureType);

        int used = usageRepository.findByTenantIdAndFeatureTypeAndYearMonth(tenantId, featureType, yearMonth)
                .map(FreeTierUsage::getUsageCount)
                .orElse(0);

        log.debug("Quota status: tenantId={}, feature={}, used={}/{}, month={}",
                  tenantId, featureType, used, limit, yearMonth);

        return new QuotaStatusResponse(
                featureType.name(),
                used,
                limit,
                used >= limit,
                yearMonth
        );
    }

    @Transactional
    public boolean tryConsumeFreeTier(Long tenantId, FeatureType featureType) {
        // Spec 048 — unlimited-plan tenants never exhaust the free tier (and thus
        // never reach the coin-spend path for free-tier-gated features).
        if (billingProperties.isUnlimited(tenantId)) {
            log.debug("Free tier bypass (unlimited tenant): tenantId={}, feature={}", tenantId, featureType);
            return true;
        }
        String yearMonth = getCurrentYearMonth();
        int limit = getQuotaLimit(featureType);

        // Atomic + race-free: ensure the counter row exists (idempotent
        // ON CONFLICT DO NOTHING), then check-and-increment in a single
        // conditional UPDATE. The old find-or-create + save path raced under
        // concurrency (many people chatting the same demo profile) into a
        // duplicate-key 500 and lost increments. (Demo hardening 2026-06-25.)
        usageRepository.ensureRow(tenantId, featureType.name(), yearMonth);
        boolean consumed = usageRepository.tryIncrement(tenantId, featureType.name(), yearMonth, limit) > 0;

        log.debug("Free tier {}: tenantId={}, feature={}, limit={}",
                  consumed ? "consumed" : "exhausted", tenantId, featureType, limit);
        return consumed;
    }

    String getCurrentYearMonth() {
        return LocalDate.now().format(YEAR_MONTH_FORMAT);
    }

    private int getQuotaLimit(FeatureType featureType) {
        return switch (featureType) {
            case CHAT_MESSAGE -> billingProperties.getFreeTier().getChatMessagesPerMonth();
            case LINKEDIN_DRAFT -> billingProperties.getFreeTier().getLinkedinDraftsPerMonth();
            case LINKEDIN_SUGGESTION -> 1; // 1 free suggestion per section
        };
    }
}
