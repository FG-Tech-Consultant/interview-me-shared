package com.interviewme.service;

import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PM Gap B — resolves the user-facing locale for AI-generated text output.
 *
 * <p>Resolution order (first non-blank wins):
 * <ol>
 *   <li>{@code profile.locale} of {@code userId} (their stored preference; {@code null} = unknown,
 *       Spec 061 follow-up). Pass the OWNER's userId only for owner-facing output (emails to the
 *       owner, AI text the owner generates); visitor-facing paths pass the visitor's own userId
 *       or {@code null}, so the visitor's {@code Accept-Language} decides what they see.</li>
 *   <li>{@code Accept-Language} request header (the visitor's browser/UI language —
 *       critical for anonymous public-job visitors who never set a profile locale)</li>
 *   <li>{@code company.locale} of the user's tenant (when no profile / no header,
 *       e.g. an admin-side LinkedIn draft)</li>
 *   <li>Hard fallback: {@code "en"}</li>
 * </ol>
 *
 * <p>Multi-tenant: locale is read from the authenticated principal/tenant when
 * available, never from the request path or query. Cross-tenant probes are not
 * possible because we look up the profile by {@code userId} and the company by
 * {@code tenantId}, both of which come from the JWT principal in the calling
 * controller. The {@code Accept-Language} header is request-scoped and carries
 * no tenant context — it is purely a UI-language hint.
 *
 * <p>Agent A locale-aware LLM prompts: this resolver feeds {@code JobFitChatService},
 * {@code ApplicationChatService} and {@code JobFitFromProfileService}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LocaleResolverService {

    /** Hard fallback when neither user, header, nor tenant declares a locale. */
    public static final String DEFAULT_LOCALE = "en";

    /**
     * Spec 061 — the locales the platform speaks (UI, emails, AI output). Same set as the
     * frontend i18n config. Anything else is normalized to {@code null} by {@link #normalize}.
     */
    public static final java.util.List<String> SUPPORTED_LOCALES = java.util.List.of("en", "pt-BR", "es");

    private final ProfileRepository profileRepository;
    private final CompanyRepository companyRepository;

    /**
     * Resolve locale for the (userId, tenantId) pair without an Accept-Language
     * hint. Kept for back-compat with callers that have no request context
     * (e.g. background jobs); behaves like the 3-arg form with a {@code null}
     * header.
     */
    @Transactional(readOnly = true)
    public String resolve(Long tenantId, Long userId) {
        return resolve(tenantId, userId, null);
    }

    /**
     * Resolve locale for the (userId, tenantId) pair with an optional
     * {@code Accept-Language} header from the calling request.
     *
     * @param tenantId        tenant of the calling user (may be null for anonymous calls)
     * @param userId          id of the calling user; null for unauthenticated/system calls
     * @param acceptLanguage  raw {@code Accept-Language} request header; null/blank ignored
     * @return BCP47-ish locale code, never null/blank — at minimum {@value #DEFAULT_LOCALE}
     */
    @Transactional(readOnly = true)
    public String resolve(Long tenantId, Long userId, String acceptLanguage) {
        if (userId != null) {
            String fromProfile = profileRepository.findByUserIdAndDeletedAtIsNull(userId)
                .map(p -> p.getLocale())
                .filter(s -> s != null && !s.isBlank())
                .orElse(null);
            if (fromProfile != null) return fromProfile;
        }
        String fromHeader = parseAcceptLanguage(acceptLanguage);
        if (fromHeader != null) return fromHeader;
        if (tenantId != null) {
            String fromCompany = companyRepository.findByTenantId(tenantId)
                .map(c -> c.getLocale())
                .filter(s -> s != null && !s.isBlank())
                .orElse(null);
            if (fromCompany != null) return fromCompany;
        }
        return DEFAULT_LOCALE;
    }

    /**
     * Parse the leftmost (highest-q) tag from an {@code Accept-Language}
     * header and normalize it to one of our supported locales.
     *
     * <p>Supported set is the same as the frontend i18n config: {@code en},
     * {@code pt-BR} and {@code es} (Spec 061). Other tags fall through to
     * {@code null} so the resolver can move on to {@code company.locale} or
     * the hard fallback.
     *
     * @return {@code "pt-BR"}, {@code "en"}, {@code "es"} or {@code null} when
     *         the header is blank/unparseable/unsupported
     */
    public static String parseAcceptLanguage(String header) {
        if (header == null || header.isBlank()) return null;
        // Take leftmost tag — browsers send the user's preferred language
        // first; q-weights are an optimization that rarely changes the head.
        String first = header.split(",")[0].trim();
        if (first.isEmpty()) return null;
        // Strip ;q=... if present.
        int semi = first.indexOf(';');
        if (semi >= 0) first = first.substring(0, semi).trim();
        return normalize(first);
    }

    /**
     * Spec 061 — map a BCP-47-ish tag to one of {@link #SUPPORTED_LOCALES}:
     * {@code pt*} → {@code pt-BR}, {@code en*} → {@code en}, {@code es*} → {@code es}
     * ({@code es-ES}, {@code es-419}, {@code es_MX}…). Returns {@code null} for anything else.
     */
    public static String normalize(String tag) {
        if (tag == null || tag.isBlank()) return null;
        String lower = tag.trim().toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("pt")) return "pt-BR";
        if (lower.startsWith("en")) return "en";
        if (lower.startsWith("es")) return "es";
        return null;
    }

    /**
     * Map a locale tag to a human-readable language name for prompt
     * injection. Keeping this centralized means the same wording flows to
     * every LLM-driven service.
     */
    public static String humanLanguageName(String locale) {
        if (locale == null) return "English";
        String l = locale.toLowerCase(java.util.Locale.ROOT);
        if (l.startsWith("pt")) return "Portuguese (Brazil)";
        if (l.startsWith("es")) return "Spanish";
        return "English";
    }
}
