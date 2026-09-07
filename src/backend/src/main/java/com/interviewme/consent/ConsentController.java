package com.interviewme.consent;

import com.interviewme.consent.LegalController.ForgetMeResponse;
import com.interviewme.repository.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Spec 039 — authenticated forget-me. Acts ONLY on the identity proven by the
 * JWT (email from {@link Authentication}); {@code confirmEmail} is a UI-level
 * "type your email to confirm" double-check, not an authorization input.
 */
@RestController
@RequestMapping("/api/v1/consent")
@RequiredArgsConstructor
@Slf4j
public class ConsentController {

    private final ForgetMeService forgetMeService;
    private final UserRepository userRepository;

    public record AuthedForgetMeRequest(
        @Size(max = 50) List<String> sessionTokens,
        @NotBlank String confirmEmail,
        @Size(max = 10) String locale,
        /** Optional, volunteered follow-up channel (stored on the FORGET_ME audit row). */
        @Email @Size(max = 300) String contactEmail,
        /** Optional exit feedback. */
        @Size(max = 1000) String reason
    ) {}

    @PostMapping("/forget-me")
    public ResponseEntity<ForgetMeResponse> forgetMe(@Valid @RequestBody AuthedForgetMeRequest request,
                                                     Authentication authentication) {
        String email = authentication.getName();
        if (!email.equalsIgnoreCase(request.confirmEmail().trim())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "errors.forgetMe.confirmEmailMismatch");
        }
        var user = userRepository.findByEmail(email)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        log.info("Authed forget-me request user_id={}", user.getId());
        ForgetMeResult result = forgetMeService.forgetLoggedUser(
            user.getId(), email, request.sessionTokens(), request.locale(),
            request.contactEmail(), request.reason());
        return ResponseEntity.ok(ForgetMeResponse.from(result));
    }
}
