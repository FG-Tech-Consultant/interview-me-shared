package com.interviewme.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "notification.email")
public class NotificationProperties {
    private boolean enabled = false;
    private String from;
    private int delayMinutes = 60;
    private String baseUrl = "http://localhost:8080";
    /** Spec 048 — operational alert recipient. Blank → falls back to {@code from}. */
    private String adminTo;

    public String resolveAdminTo() {
        return (adminTo != null && !adminTo.isBlank()) ? adminTo : from;
    }
}
