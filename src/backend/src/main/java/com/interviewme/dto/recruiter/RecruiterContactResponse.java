package com.interviewme.dto.recruiter;

public record RecruiterContactResponse(
    boolean success,
    Long notificationId,
    boolean emailDelivered,
    String message
) {}
