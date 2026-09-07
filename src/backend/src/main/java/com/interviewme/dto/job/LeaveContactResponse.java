package com.interviewme.dto.job;

public record LeaveContactResponse(
    boolean success,
    Long applicationId,
    boolean alreadyExisted,
    String message
) {}
