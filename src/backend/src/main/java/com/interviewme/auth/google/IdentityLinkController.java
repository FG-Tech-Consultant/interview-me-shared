package com.interviewme.auth.google;

import com.interviewme.auth.google.dto.LinkedIdentityResponse;
import com.interviewme.model.User;
import com.interviewme.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Wave 26 (spec 018-google-oauth-signin) — manage federated identities for the
 * current authenticated user.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>{@code GET /api/v1/me/identities} — list (currently Google only).</li>
 *   <li>{@code DELETE /api/v1/me/identities/google} — unlink Google.
 *       400 {@code PASSWORD_REQUIRED} if {@code passwordHash IS NULL} (would
 *       lock the user out). 404 {@code NOT_LINKED} if {@code googleSubjectId IS NULL}.</li>
 * </ul>
 *
 * <p>Linking is initiated via browser navigation to
 * {@code /oauth2/authorization/google} — handled by Spring Security on the
 * Order(0) chain. There is intentionally no JSON link endpoint: the OIDC flow
 * is browser-redirect-based, not API-based.
 *
 * <p>Tenant gate: lookup is bound to {@code authentication.getName()} (email),
 * which is itself tenant-bound via the JWT. Cross-tenant access impossible by
 * construction (no userId in path / body).
 */
@RestController
@RequestMapping("/api/v1/me/identities")
@RequiredArgsConstructor
@Slf4j
public class IdentityLinkController {

    private final UserRepository userRepository;

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<List<LinkedIdentityResponse>> listIdentities(Authentication authentication) {
        User user = currentUser(authentication);
        boolean linked = user.getGoogleSubjectId() != null;
        String maskedEmail = linked ? maskEmail(user.getEmail()) : null;

        // linkedAt: we don't currently store the link timestamp separately; use
        // user.createdAt as a proxy for Google-only users, null otherwise. A
        // future migration can add `google_linked_at` if product needs it.
        var resp = new LinkedIdentityResponse(
            "google",
            linked,
            maskedEmail,
            linked ? user.getCreatedAt() : null
        );
        return ResponseEntity.ok(List.of(resp));
    }

    @DeleteMapping("/google")
    @Transactional
    public ResponseEntity<Void> unlinkGoogle(Authentication authentication) {
        User user = currentUser(authentication);

        if (user.getGoogleSubjectId() == null) {
            throw new NotLinkedException();
        }
        if (user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
            // Would lock the user out — block until they set a password.
            throw new PasswordRequiredException();
        }

        user.setGoogleSubjectId(null);
        userRepository.save(user);
        log.info("Google identity unlinked: tenant_id={} user_id={}", user.getTenantId(), user.getId());
        return ResponseEntity.noContent().build();
    }

    // ---------- helpers ----------

    private User currentUser(Authentication authentication) {
        if (authentication == null || authentication.getName() == null) {
            throw new AccessDeniedException("Not authenticated");
        }
        return userRepository.findByEmail(authentication.getName())
            .orElseThrow(() -> new UsernameNotFoundException(
                "User not found: " + authentication.getName()));
    }

    /** Best-effort email mask: keep the first char of the local part + the domain. */
    static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return email;
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String domain = email.substring(at);
        if (local.length() <= 1) return local + "***" + domain;
        return local.charAt(0) + "***" + domain;
    }

    // ---------- error mapping (RFC 7807) ----------

    private static class NotLinkedException extends RuntimeException {}
    private static class PasswordRequiredException extends RuntimeException {}

    @ExceptionHandler(NotLinkedException.class)
    public ResponseEntity<ProblemDetail> handleNotLinked(NotLinkedException e) {
        ProblemDetail pd = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        pd.setTitle("Not Linked");
        pd.setDetail("Google is not currently linked to this account.");
        pd.setProperty("code", "NOT_LINKED");
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }

    @ExceptionHandler(PasswordRequiredException.class)
    public ResponseEntity<ProblemDetail> handlePasswordRequired(PasswordRequiredException e) {
        ProblemDetail pd = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        pd.setTitle("Password Required");
        pd.setDetail("Set a password before unlinking Google to avoid lockout.");
        pd.setProperty("code", "PASSWORD_REQUIRED");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(pd);
    }
}
