package com.interviewme.consent;

import com.interviewme.config.LegalProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spec 039 — public legal endpoints: terms/privacy metadata + anonymous
 * forget-me. Lives under {@code /api/public/**} (permitAll chain).
 *
 * <p>Anonymous forget-me is safe to expose unauthenticated because deletion
 * is scoped to the tokens the caller presents — tokens only the subject's own
 * browser holds (see {@link ForgetMeService} trust model).
 */
@RestController
@RequestMapping("/api/public/legal")
@RequiredArgsConstructor
@Slf4j
public class LegalController {

    private final LegalProperties legalProperties;
    private final ForgetMeService forgetMeService;
    private final PolicyService policyService;

    public record LegalMetaResponse(String termsVersion, String effectiveDate, String contactEmail,
                                    String controllerName, String controllerCnpj, String controllerLocation,
                                    /** Spec 040 — data-driven current versions the chat consent gate echoes back. */
                                    List<PolicyService.PolicyVersion> policies) {}

    public record AnonForgetMeRequest(
        @Size(max = 50) List<String> sessionTokens,
        @Size(max = 50) List<String> visitorTokens,
        @Size(max = 10) String locale,
        /** Optional, volunteered follow-up channel (stored on the FORGET_ME audit row). */
        @Email @Size(max = 300) String contactEmail,
        /** Optional exit feedback. */
        @Size(max = 1000) String reason
    ) {}

    public record ForgetMeResponse(
        int deletedChatSessions,
        int deletedChatMessages,
        int deletedLeads,
        int deletedVisitors,
        int deletedVisits,
        int anonymizedConsents,
        /** Spec 050 — RAG audit rows removed (raw question + retrieved context + answer). */
        int deletedRagAudits,
        boolean nothingToDelete
    ) {
        static ForgetMeResponse from(ForgetMeResult r) {
            return new ForgetMeResponse(r.deletedChatSessions(), r.deletedChatMessages(),
                r.deletedLeads(), r.deletedVisitors(), r.deletedVisits(),
                r.anonymizedConsents(), r.deletedRagAudits(), r.nothingToDelete());
        }
    }

    /** Terms/privacy document metadata — the UI shows version + effective date from here. */
    @GetMapping("/meta")
    public ResponseEntity<LegalMetaResponse> meta() {
        return ResponseEntity.ok(new LegalMetaResponse(
            legalProperties.getTermsVersion(),
            legalProperties.getEffectiveDate(),
            legalProperties.getContactEmail(),
            legalProperties.getControllerName(),
            legalProperties.getControllerCnpj(),
            legalProperties.getControllerLocation(),
            policyService.currentVersions()));
    }

    /**
     * Anonymous forget-me — deletes the tracked footprint reachable from the
     * browser-held tokens. Transaction boundary is in the service (AGENTS.md
     * rule: no controller @Transactional on paths that convert errors to
     * responses).
     */
    @PostMapping("/forget-me")
    public ResponseEntity<ForgetMeResponse> forgetMe(@Valid @RequestBody AnonForgetMeRequest request,
                                                     HttpServletRequest httpRequest) {
        int tokenCount = request.sessionTokens() == null ? 0 : request.sessionTokens().size();
        int visitorCount = request.visitorTokens() == null ? 0 : request.visitorTokens().size();
        log.info("Anon forget-me request tokens={} visitorTokens={}", tokenCount, visitorCount);
        ForgetMeResult result = forgetMeService.forgetAnon(
            request.sessionTokens(), request.visitorTokens(), request.locale(),
            request.contactEmail(), request.reason());
        return ResponseEntity.ok(ForgetMeResponse.from(result));
    }
}
