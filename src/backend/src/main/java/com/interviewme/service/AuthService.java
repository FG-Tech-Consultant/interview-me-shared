package com.interviewme.service;

import com.interviewme.auth.JwtIssuanceService;
import com.interviewme.common.dto.AuthResponse;
import com.interviewme.common.dto.ClaimRequest;
import com.interviewme.common.dto.CompleteProfileRequest;
import com.interviewme.common.dto.LoginRequest;
import com.interviewme.common.dto.RegisterRequest;
import com.interviewme.common.dto.UserInfoResponse;
import com.interviewme.common.util.CpfValidator;
import com.interviewme.event.UserRegisteredEvent;
import com.interviewme.model.Tenant;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;

@Service
@Slf4j
public class AuthService implements UserDetailsService {

    private static final String ROLE_CANDIDATE = "USER";

    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtIssuanceService jwtIssuanceService;
    private final AuthenticationManager authenticationManager;
    private final ApplicationEventPublisher eventPublisher;
    private final ProfileRepository profileRepository;

    public AuthService(UserRepository userRepository,
                       TenantRepository tenantRepository,
                       PasswordEncoder passwordEncoder,
                       JwtIssuanceService jwtIssuanceService,
                       @Lazy AuthenticationManager authenticationManager,
                       ApplicationEventPublisher eventPublisher,
                       ProfileRepository profileRepository) {
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtIssuanceService = jwtIssuanceService;
        this.authenticationManager = authenticationManager;
        this.eventPublisher = eventPublisher;
        this.profileRepository = profileRepository;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        log.info("Registering new user: {}", request.email());

        // Check if user already exists
        if (userRepository.findByEmail(request.email()).isPresent()) {
            throw new IllegalArgumentException("Email already exists");
        }

        // 2026-05-06 PM feedback #5 — CPF anti-fake-account guard.
        // @CpfValid checked the checksum; we strip formatting before
        // persistence so two equivalent inputs ("123.456.789-00" and
        // "12345678900") collide on the DB partial unique index. LGPD:
        // do not log the CPF value — only that one was supplied.
        String normalizedCpf = CpfValidator.stripFormatting(request.cpf());
        if (normalizedCpf != null && !normalizedCpf.isBlank()) {
            if (userRepository.findByCpf(normalizedCpf).isPresent()) {
                // i18n key — frontend maps to localized helperText. Mapped
                // by GlobalExceptionHandler to HTTP 409 Conflict.
                throw new IllegalArgumentException("errors.cpfAlreadyRegistered");
            }
        }

        // Create new tenant
        Tenant tenant = new Tenant();
        tenant.setName(request.tenantName());
        tenant.setCreatedAt(OffsetDateTime.now());
        tenant = tenantRepository.save(tenant);
        log.info("Created tenant: {} with ID: {}", tenant.getName(), tenant.getId());

        // Create new user
        User user = new User();
        user.setEmail(request.email());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setTenantId(tenant.getId());
        user.setCpf(normalizedCpf);
        user.setCreatedAt(OffsetDateTime.now());
        user = userRepository.save(user);
        log.info("Created user: {} with ID: {}", user.getEmail(), user.getId());

        // Generate JWT token (Wave 26: delegated to JwtIssuanceService)
        String token = jwtIssuanceService.issueForUser(user);

        // Publish registration event for welcome email
        eventPublisher.publishEvent(new UserRegisteredEvent(
                user.getId(), tenant.getId(), user.getEmail(), tenant.getName(), Instant.now(),
                LocaleResolverService.normalize(request.locale())));

        return new AuthResponse(token, user.getEmail(), user.getTenantId(), user.getRole());
    }

    /**
     * Spec 041 — a professional claims a partner-provisioned account: validates
     * the one-time claim token, sets the password, marks the account claimed,
     * and returns a first-party JWT (auto-login). Consent for the accepted Terms
     * is recorded by the controller (needs ip/user-agent).
     */
    @Transactional
    public AuthResponse claim(ClaimRequest request) {
        String hash = com.interviewme.util.TokenHashUtil.sha256Hex(request.token());
        User user = userRepository.findByClaimTokenHash(hash)
                .orElseThrow(() -> new IllegalArgumentException("errors.claimTokenInvalid"));
        if (user.getClaimedAt() != null) {
            throw new IllegalArgumentException("errors.claimAlreadyDone");
        }
        if (user.getClaimTokenExpiresAt() == null
                || user.getClaimTokenExpiresAt().isBefore(OffsetDateTime.now())) {
            throw new IllegalArgumentException("errors.claimTokenExpired");
        }
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setClaimedAt(OffsetDateTime.now());
        user.setClaimTokenHash(null);
        user.setClaimTokenExpiresAt(null);
        user = userRepository.save(user);
        String token = jwtIssuanceService.issueForUser(user);
        // Spec 061 follow-up — the professional's own UI language at claim time replaces the
        // partner's provisioning hint on the profile (unsupported/blank hint: keep what is there).
        String claimLocale = LocaleResolverService.normalize(request.locale());
        if (claimLocale != null) {
            final Long claimedUserId = user.getId();
            profileRepository.findByUserIdAndDeletedAtIsNull(claimedUserId).ifPresent(profile -> {
                profile.setLocale(claimLocale);
                profileRepository.save(profile);
            });
        }
        log.info("account_claimed user_id={} tenant_id={} locale={}", user.getId(), user.getTenantId(), claimLocale);
        return new AuthResponse(token, user.getEmail(), user.getTenantId(), user.getRole());
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        log.info("Login attempt for user: {}", request.email());

        // Authenticate
        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        request.email(),
                        request.password()
                )
        );

        // Get user details
        User user = userRepository.findByEmail(request.email())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        // Generate JWT token (Wave 26: delegated to JwtIssuanceService)
        String token = jwtIssuanceService.issueForUser(user);

        log.info("User logged in successfully: {}", user.getEmail());

        return new AuthResponse(token, user.getEmail(), user.getTenantId(), user.getRole());
    }

    @Transactional(readOnly = true)
    public UserInfoResponse getCurrentUser(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        return toUserInfoResponse(user);
    }

    /**
     * 2026-05-06 PM feedback #5 (gap A) — one-shot CPF capture for users
     * who landed without one (Google OAuth signups, legacy pre-CPF rows).
     *
     * <p>Idempotency: once a user has a CPF set, this endpoint returns
     * 409 {@code errors.cpfAlreadyRegistered} for that same user — we
     * intentionally do <em>not</em> support changing the CPF here. CPFs
     * are also globally unique across tenants (DB partial unique index),
     * so a value already used by someone else also returns 409.
     *
     * <p>LGPD: never log the raw CPF value. The field is sensitive
     * personal data and the redaction list ({@code QueryStringRedactor})
     * already excludes it from query-string audit rows.
     */
    @Transactional
    public UserInfoResponse completeProfile(String email, CompleteProfileRequest request) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        // Already-completed: this is a one-shot. Don't allow rotating CPFs.
        if (user.getCpf() != null && !user.getCpf().isBlank()) {
            throw new IllegalArgumentException("errors.cpfAlreadyRegistered");
        }

        // @CpfValid already ran; defensive re-strip mirrors register().
        String normalizedCpf = CpfValidator.stripFormatting(request.cpf());
        if (normalizedCpf == null || normalizedCpf.isBlank()) {
            throw new IllegalArgumentException("errors.cpfRequired");
        }

        // Global uniqueness check (cross-tenant — partial unique index).
        // Native query — bypasses the {@code tenantFilter} Hibernate filter
        // that {@code TenantFilterAspect} enables on every JPA-managed
        // repository call for authenticated principals. Without this,
        // {@link UserRepository#findByCpf(String)} returns empty for a CPF
        // owned by another tenant, the request proceeds to save, and the
        // DB unique index ({@code idx_users_cpf}) throws a
        // {@code DataIntegrityViolationException} at flush → HTTP 500.
        if (userRepository.existsByCpfAcrossTenants(normalizedCpf)) {
            throw new IllegalArgumentException("errors.cpfAlreadyRegistered");
        }

        user.setCpf(normalizedCpf);
        user = userRepository.save(user);
        log.info("complete_profile cpf_set tenant_id={} user_id={}", user.getTenantId(), user.getId());

        return toUserInfoResponse(user);
    }

    private UserInfoResponse toUserInfoResponse(User user) {
        boolean hasPassword = user.getPasswordHash() != null && !user.getPasswordHash().isBlank();
        boolean cpfMissing = user.getCpf() == null || user.getCpf().isBlank();
        // CPF only applies to candidate (USER) accounts. COMPANY_ADMIN /
        // ADMIN never see the gate — they're acting on behalf of a
        // company tenant, not a Brazilian individual.
        boolean cpfRequired = cpfMissing && ROLE_CANDIDATE.equals(user.getRole());

        // 2026-05-07 bug fix — surface the formatted CPF on /auth/me so
        // the Profile editor can read CPF status from the User row even
        // when no Profile has been created yet (Google signup → CPF gate
        // → editor opens before profile creation; /profiles/me returns
        // 404 and the editor used to lose the CPF entirely).
        // LGPD: /auth/me is self-only — no cross-user CPF leakage. Never
        // logged at INFO/DEBUG with the value.
        String formattedCpf = cpfMissing ? null : CpfValidator.format(user.getCpf());

        return new UserInfoResponse(
                user.getId(),
                user.getEmail(),
                user.getTenantId(),
                user.getRole(),
                user.getCreatedAt() == null ? null : user.getCreatedAt().toString(),
                hasPassword,
                cpfRequired,
                formattedCpf
        );
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        return userRepository.findByEmail(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + username));
    }
}
