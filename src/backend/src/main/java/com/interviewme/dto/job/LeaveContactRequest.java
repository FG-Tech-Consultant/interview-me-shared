package com.interviewme.dto.job;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Anonymous public-job leave-contact payload. The candidate optionally
 * consents to sharing their JobFit chat session with the recruiter via
 * {@link #shareConversation}. The fit score is always sent when present
 * (per Fernando 2026-05-06: "o fit sempre vai mesmo que não tenha feito
 * análise"), independent of the share flag.
 *
 * <p>{@code shareConversation} is a boxed {@link Boolean} so legacy
 * frontends that don't send the flag default to {@code true} server-side.
 */
public record LeaveContactRequest(
    @NotBlank @Size(max = 255) String name,
    @NotBlank @Email @Size(max = 255) String email,
    @Size(max = 50) String phone,
    @Size(max = 255) String linkedin,
    List<String> otherLinks,
    UUID chatSessionToken,
    Integer fitScore,
    String notes,
    Boolean shareConversation
) {
    /**
     * Effective share flag — defaults to {@code true} when the client omits
     * the field, so the recruiter still receives transcript context for
     * pre-flag clients (the new UX default).
     */
    public boolean shareConversationOrDefault() {
        return shareConversation == null || shareConversation;
    }
}
