package com.interviewme.dto.recruiter;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record RecruiterContactRequest(
    @NotNull ContactType contactType,
    @NotBlank @Size(max = 200) String subject,
    @NotBlank @Size(max = 5000) String body,
    String videoLink,
    List<String> proposedTimes
) {
    public enum ContactType {
        CALL_INVITE,
        MESSAGE
    }
}
