package com.interviewme.auth.google;

import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Wave 26 (spec 018-google-oauth-signin) — resolves Google OIDC claims to a
 * first-party {@link User} row.
 *
 * <p>Resolution priority (per spec REQ-003):
 * <ol>
 *   <li>Find by {@code google_subject_id == sub} → return existing User (Story 3).</li>
 *   <li>Else find by {@code email}:
 *     <ul>
 *       <li>If found AND {@code google_subject_id IS NULL} → auto-link
 *           (Story 2; gated by {@code email_verified=true}).</li>
 *       <li>If found AND {@code google_subject_id} is set to a different sub →
 *           reject with {@code account_mismatch}.</li>
 *     </ul>
 *   </li>
 *   <li>Else create a brand-new Tenant + User (Story 1, role=USER).</li>
 * </ol>
 *
 * <p>Cross-cutting:
 * <ul>
 *   <li>{@code email_verified=false} → reject 401 with {@code email_not_verified}.
 *       Never auto-create. Never auto-link.</li>
 *   <li>Logging uses sha256-truncated subject hash, never the raw {@code sub}.</li>
 *   <li>Tenant name uses disambiguation suffix on collision (existing tenant.name UNIQUE).</li>
 * </ul>
 */
@Service
@Slf4j
public class GoogleOAuth2UserService extends OidcUserService {

    private static final int MAX_TENANT_NAME_SUFFIX = 99;

    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;

    public GoogleOAuth2UserService(UserRepository userRepository,
                                   TenantRepository tenantRepository) {
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
    }

    @Override
    @Transactional
    public OidcUser loadUser(OidcUserRequest userRequest) throws OAuth2AuthenticationException {
        OidcUser oidcUser = super.loadUser(userRequest);
        User internal = resolveOrCreate(
            oidcUser.getSubject(),
            oidcUser.getEmail(),
            oidcUser.getEmailVerified(),
            oidcUser.getFullName()
        );
        return wrap(oidcUser, internal);
    }

    /**
     * Pure resolution logic — extracted so unit tests can drive it without a
     * full Spring Security OIDC stack.
     */
    @Transactional
    public User resolveOrCreate(String subject,
                                String email,
                                Boolean emailVerified,
                                String fullName) throws OAuth2AuthenticationException {
        if (subject == null || subject.isBlank()) {
            throw new OAuth2AuthenticationException(
                new OAuth2Error("subject_missing", "Google did not return a subject claim", null));
        }
        if (email == null || email.isBlank()) {
            log.warn("Google sign-in: provider returned no email claim; rejecting.");
            throw new OAuth2AuthenticationException(
                new OAuth2Error("email_missing", "Google did not return an email claim", null));
        }
        if (!Boolean.TRUE.equals(emailVerified)) {
            log.warn("Google sign-in: rejected — email_verified=false. subject_hash={}",
                hashSubject(subject));
            throw new OAuth2AuthenticationException(
                new OAuth2Error("email_not_verified",
                    "Google email is not verified", null));
        }

        // Branch 1 — find by google_subject_id
        Optional<User> bySubject = userRepository.findByGoogleSubjectId(subject);
        if (bySubject.isPresent()) {
            User existing = bySubject.get();
            log.info("Google sign-in: outcome=already_linked tenant_id={} user_id={} subject_hash={}",
                existing.getTenantId(), existing.getId(), hashSubject(subject));
            return existing;
        }

        // Branch 2 — find by email
        Optional<User> byEmail = userRepository.findByEmail(email);
        if (byEmail.isPresent()) {
            User existing = byEmail.get();
            if (existing.getGoogleSubjectId() == null) {
                // Auto-link (Story 2)
                existing.setGoogleSubjectId(subject);
                User saved = userRepository.save(existing);
                log.info("Google sign-in: outcome=linked tenant_id={} user_id={} subject_hash={}",
                    saved.getTenantId(), saved.getId(), hashSubject(subject));
                return saved;
            } else {
                // Mismatch — same email, different sub
                log.warn("Google sign-in: outcome=rejected_account_mismatch user_id={} subject_hash={}",
                    existing.getId(), hashSubject(subject));
                throw new OAuth2AuthenticationException(
                    new OAuth2Error("account_mismatch",
                        "Google account mismatch — sign in with email/password and re-link in Settings", null));
            }
        }

        // Branch 3 — fresh signup (Story 1)
        Tenant tenant = createTenantWithDisambiguation(fullName, email);
        User newUser = new User();
        newUser.setEmail(email);
        newUser.setPasswordHash(null); // Google-only — no local password
        newUser.setTenantId(tenant.getId());
        newUser.setRole("USER");
        newUser.setSearchableByRecruiters(false);
        newUser.setGoogleSubjectId(subject);
        newUser.setCreatedAt(OffsetDateTime.now());
        User saved = userRepository.save(newUser);

        log.info("Google sign-in: outcome=created tenant_id={} user_id={} subject_hash={}",
            saved.getTenantId(), saved.getId(), hashSubject(subject));

        return saved;
    }

    /**
     * Creates a tenant named "Tenant of {Google name}" with a {@code (N)} suffix
     * if the name is already taken. Falls back to email local-part if Google
     * provided no name.
     */
    private Tenant createTenantWithDisambiguation(String name, String email) {
        String base;
        if (name != null && !name.isBlank()) {
            base = "Tenant of " + name.trim();
        } else {
            String localPart = email.contains("@") ? email.substring(0, email.indexOf('@')) : email;
            base = "Tenant of " + localPart;
        }

        String candidate = base;
        for (int i = 2; i <= MAX_TENANT_NAME_SUFFIX; i++) {
            if (tenantRepository.findByName(candidate).isEmpty()) {
                Tenant t = new Tenant();
                t.setName(candidate);
                t.setCreatedAt(OffsetDateTime.now());
                return tenantRepository.save(t);
            }
            candidate = base + " (" + i + ")";
        }

        // Pathological: 99 collisions. Fall back to email-uniqueness anchor.
        candidate = base + " [" + email + "]";
        Tenant t = new Tenant();
        t.setName(candidate);
        t.setCreatedAt(OffsetDateTime.now());
        return tenantRepository.save(t);
    }

    /**
     * Wraps the upstream Google OIDC user with our internal {@link User}'s
     * authorities. The success handler picks the User up by looking up email
     * from the OidcUser principal.
     */
    private OidcUser wrap(OidcUser upstream, User internalUser) {
        return new DefaultOidcUser(
            internalUser.getAuthorities(),
            upstream.getIdToken(),
            upstream.getUserInfo()
        );
    }

    /**
     * Sha256-hashes a Google sub and returns the first 16 hex chars for log
     * correlation. Never log the raw {@code sub} (Constitution Principle 7).
     */
    static String hashSubject(String subject) {
        if (subject == null) return "null";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hashed = md.digest(subject.getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(hashed);
            return hex.substring(0, Math.min(16, hex.length()));
        } catch (NoSuchAlgorithmException e) {
            return "no-sha256";
        }
    }
}
