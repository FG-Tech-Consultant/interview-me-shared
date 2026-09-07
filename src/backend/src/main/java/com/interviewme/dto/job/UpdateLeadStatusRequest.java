package com.interviewme.dto.job;

import com.interviewme.model.ApplicationStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateLeadStatusRequest(
    @NotNull ApplicationStatus status
) {}
