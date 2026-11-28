package com.interviewme.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Spec 039 — versioned legal documents (Terms of Use + Privacy Policy).
 *
 * <p>{@code termsVersion} is the single source of truth stamped on every
 * {@code consent_record} row — the client never supplies it. Bumping the
 * version here (paired with new legal text in the frontend i18n bundle) is
 * what enables a future re-acceptance flow.
 */
@Data
@Component
@ConfigurationProperties(prefix = "interviewme.legal")
public class LegalProperties {

    /** Version of the legal documents currently in force. */
    private String termsVersion = "1.4";

    /** Effective date of the documents (ISO-8601 date, shown on the pages). */
    private String effectiveDate = "2026-11-28";

    /** Contact channel for privacy/data-subject requests (LGPD Art. 18). */
    private String contactEmail = "tech.fernando.gomes@gmail.com";

    /** LGPD art. 41 / Decreto 7.962-2013 — controller identification (shown on the legal pages). */
    private String controllerName = "FHSG Software & Entertainment";
    private String controllerCnpj = "24.630.201/0001-30";
    private String controllerLocation = "Maringá/PR, Brazil";
}
