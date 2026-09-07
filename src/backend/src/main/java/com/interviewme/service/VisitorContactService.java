package com.interviewme.service;

import com.interviewme.model.NotificationType;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.common.exception.PublicProfileNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spec 048 — anonymous visitor leaves contact details on a public profile
 * (offered when chat can't process — credits exhausted / provider down — but
 * valid any time). Creates an in-platform notification for the owner and fires
 * the existing contact email. No new tables: the notification IS the record.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VisitorContactService {

    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final EmailNotificationService emailNotificationService;

    public record VisitorContactResult(boolean notified) {
    }

    @Transactional
    public VisitorContactResult leaveContact(String slug, String visitorName, String visitorEmail,
                                             String visitorCompany, String message) {
        Profile profile = profileRepository.findBySlugAndDeletedAtIsNull(slug)
            .orElseThrow(() -> new PublicProfileNotFoundException(slug));
        User owner = userRepository.findById(profile.getUserId())
            .orElseThrow(() -> new IllegalStateException("Owner user missing for profile " + profile.getId()));

        String display = visitorCompany != null && !visitorCompany.isBlank()
            ? visitorName + " (" + visitorCompany + ")"
            : visitorName;
        String body = "Contact: " + visitorEmail
            + (message != null && !message.isBlank() ? "\n\n" + message : "");

        notificationService.create(
            owner.getTenantId(),
            owner.getId(),
            NotificationType.RECRUITER_CONTACT,
            "Visitor left contact: " + display,
            body,
            "VISITOR_CONTACT",
            null);

        String firstName = profile.getFullName() != null && !profile.getFullName().isBlank()
            ? profile.getFullName().split(" ")[0]
            : "there";
        boolean emailSent = emailNotificationService.sendRecruiterContactEmail(
            owner.getEmail(),
            firstName,
            display,
            "MESSAGE",
            "Visitor wants to talk — contact left on your profile",
            body,
            null);

        log.info("Visitor contact recorded slug={} visitorEmail={} emailSent={}", slug, visitorEmail, emailSent);
        return new VisitorContactResult(true);
    }
}
