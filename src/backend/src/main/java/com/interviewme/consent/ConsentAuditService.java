package com.interviewme.consent;

import com.interviewme.config.LegalProperties;
import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;

/**
 * Spec 039 — records consent events into the append-only {@code consent_record}
 * audit table.
 *
 * <p>Write methods run in {@code REQUIRES_NEW} transactions (same pattern as
 * {@code LlmUsageTrackingService}) so a caller inside a read-only or failing
 * transaction can still persist the audit row, and callers can treat the
 * write as best-effort (catch + log, never block the user flow).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ConsentAuditService {

    private final ConsentRecordRepository consentRecordRepository;
    private final UserRepository userRepository;
    private final LegalProperties legalProperties;

    /**
     * REGISTRATION consent for a just-created account (explicit checkbox, or
     * Google OAuth click-through with {@code metadata.method=google_oauth}).
     * Idempotent per user — repeated Google logins won't duplicate the row.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordRegistrationConsent(String email, String ipAddress, String userAgent,
                                          String locale, Map<String, Object> metadata) {
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            log.warn("Consent: user not found for registration consent; skipping");
            return;
        }
        if (consentRecordRepository.existsByUserIdAndConsentType(user.getId(), ConsentType.REGISTRATION)) {
            return;
        }
        consentRecordRepository.save(ConsentRecord.builder()
            .consentType(ConsentType.REGISTRATION)
            .termsVersion(legalProperties.getTermsVersion())
            .ipAddress(truncate(ipAddress, 45))
            .userAgent(truncate(userAgent, 500))
            .locale(truncate(locale, 10))
            .userId(user.getId())
            .tenantId(user.getTenantId())
            .metadata(metadata)
            .build());
        log.info("Consent recorded: type=REGISTRATION user_id={} tenant_id={} terms_version={}",
            user.getId(), user.getTenantId(), legalProperties.getTermsVersion());
    }

    /**
     * ANON_CHAT implied consent — once per anonymous chat session. The chat
     * UI shows "by continuing you agree…" before the first message; the first
     * processed message lands here with the session token the server used.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAnonChatConsentIfAbsent(String anonSessionToken, Long tenantId,
                                              String ipAddress, String userAgent,
                                              String locale, String surface) {
        if (anonSessionToken == null || anonSessionToken.isBlank()) {
            return;
        }
        if (consentRecordRepository.existsByAnonSessionId(anonSessionToken)) {
            return;
        }
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("surface", surface);
        consentRecordRepository.save(ConsentRecord.builder()
            .consentType(ConsentType.ANON_CHAT)
            .termsVersion(legalProperties.getTermsVersion())
            .ipAddress(truncate(ipAddress, 45))
            .userAgent(truncate(userAgent, 500))
            .locale(truncate(locale, 10))
            .anonSessionId(anonSessionToken)
            .tenantId(tenantId)
            .metadata(metadata)
            .build());
        log.info("Consent recorded: type=ANON_CHAT surface={} terms_version={}",
            surface, legalProperties.getTermsVersion());
    }

    /**
     * Spec 040 — EXPLICIT anon-chat consent, recorded the moment the visitor
     * clicks "Proceed" on the in-chat gate (before any message). Keyed by the
     * visitor token so it is written once per visitor, carries the exact
     * document versions the visitor accepted, and stamps ip/user-agent/locale
     * for the audit proof. Idempotent per visitor token.
     *
     * @return true if a new consent row was written, false if one already existed
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean recordExplicitAnonChatConsent(String visitorToken, Long tenantId,
                                                 String ipAddress, String userAgent, String locale,
                                                 String surface, int termsVersion, int privacyVersion) {
        if (visitorToken == null || visitorToken.isBlank()) {
            return false;
        }
        if (consentRecordRepository.existsByAnonSessionId(visitorToken)) {
            return false;
        }
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("surface", surface);
        metadata.put("method", "explicit_gate");
        metadata.put("termsVersion", termsVersion);
        metadata.put("privacyVersion", privacyVersion);
        consentRecordRepository.save(ConsentRecord.builder()
            .consentType(ConsentType.ANON_CHAT)
            .termsVersion(truncate(String.valueOf(termsVersion), 16))
            .ipAddress(truncate(ipAddress, 45))
            .userAgent(truncate(userAgent, 500))
            .locale(truncate(locale, 10))
            .anonSessionId(truncate(visitorToken, 64))
            .tenantId(tenantId)
            .metadata(metadata)
            .build());
        log.info("Consent recorded: type=ANON_CHAT method=explicit_gate surface={} termsV={} privacyV={}",
            surface, termsVersion, privacyVersion);
        return true;
    }

    /** Whether an anon visitor has already accepted (used to gate message sending). */
    @Transactional(readOnly = true)
    public boolean hasAnonChatConsent(String visitorToken) {
        return visitorToken != null && !visitorToken.isBlank()
            && consentRecordRepository.existsByAnonSessionId(visitorToken);
    }

    /**
     * FORGET_ME proof row — deliberately carries NO subject identifiers
     * (no ip, no user-agent, no session/user id): the subject just asked to
     * be forgotten. Deletion counts go into metadata as compliance evidence.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordForgetMeProof(String locale, Map<String, Object> deletionCounts) {
        consentRecordRepository.save(ConsentRecord.builder()
            .consentType(ConsentType.FORGET_ME)
            .termsVersion(legalProperties.getTermsVersion())
            .locale(truncate(locale, 10))
            .metadata(deletionCounts)
            .build());
        // Log keys only — metadata may carry volunteered PII (contactEmail, reason)
        // and Principle 6 forbids PII in logs.
        log.info("Consent recorded: type=FORGET_ME metadataKeys={}",
            deletionCounts == null ? null : deletionCounts.keySet());
    }

    /**
     * Spec 041 — PARTNER_PROVISION consent proof. Written when a partner system
     * provisions an account on a professional's behalf: the partner asserts it
     * holds the professional's consent, and this row captures that assertion
     * (the professional later confirms on claim). Carries the partner client id
     * and any external reference in metadata for the audit trail.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordPartnerProvisionConsent(Long userId, Long tenantId, String partnerClientId,
                                              String externalRef, String locale) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("partnerClientId", partnerClientId);
        metadata.put("externalRef", externalRef);
        metadata.put("method", "partner_provision");
        consentRecordRepository.save(ConsentRecord.builder()
            .consentType(ConsentType.PARTNER_PROVISION)
            .termsVersion(legalProperties.getTermsVersion())
            .locale(truncate(locale, 10))
            .userId(userId)
            .tenantId(tenantId)
            .metadata(metadata)
            .build());
        log.info("Consent recorded: type=PARTNER_PROVISION user_id={} tenant_id={} partner_client_id={} terms_version={}",
            userId, tenantId, partnerClientId, legalProperties.getTermsVersion());
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
