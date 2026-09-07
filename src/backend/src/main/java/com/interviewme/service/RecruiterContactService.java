package com.interviewme.service;

import com.interviewme.dto.recruiter.RecruiterContactRequest;
import com.interviewme.dto.recruiter.RecruiterContactResponse;
import com.interviewme.model.Notification;
import com.interviewme.model.NotificationType;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class RecruiterContactService {

    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final EmailNotificationService emailNotificationService;

    /**
     * Lets an authenticated company contact a candidate whose profile is public
     * (i.e. has a non-null slug). Creates an in-platform notification in the
     * candidate's tenant and fires an email via {@link EmailNotificationService}.
     *
     * <p>The public-profile slug is the LGPD consent gate: if a candidate has
     * published their profile, they have implicitly opted in to in-platform
     * outreach. Profiles without a slug are not reachable by this endpoint.
     */
    @Transactional
    public RecruiterContactResponse contactCandidate(User recruiter, String candidateSlug,
                                                     RecruiterContactRequest request) {
        if (candidateSlug == null || candidateSlug.isBlank()) {
            throw new IllegalArgumentException("candidateSlug is required");
        }

        Profile candidateProfile = profileRepository.findBySlugAndDeletedAtIsNull(candidateSlug)
            .orElseThrow(() -> new EntityNotFoundException(
                "No public profile for slug=" + candidateSlug));

        User candidate = userRepository.findById(candidateProfile.getUserId())
            .orElseThrow(() -> new EntityNotFoundException(
                "Candidate user not found for profile=" + candidateProfile.getId()));

        String recruiterDisplayName = recruiter.getEmail();

        String title = switch (request.contactType()) {
            case CALL_INVITE -> "Call invite from " + recruiterDisplayName;
            case MESSAGE -> "Message from " + recruiterDisplayName;
        };

        Notification notification = notificationService.create(
            candidate.getTenantId(),
            candidate.getId(),
            NotificationType.RECRUITER_CONTACT,
            title,
            request.body(),
            "RECRUITER_CONTACT",
            recruiter.getId()
        );

        String firstName = candidateProfile.getFullName() != null
            ? candidateProfile.getFullName().split(" ")[0]
            : "there";

        boolean emailSent = emailNotificationService.sendRecruiterContactEmail(
            candidate.getEmail(),
            firstName,
            recruiterDisplayName,
            request.contactType().name(),
            request.subject(),
            request.body(),
            request.videoLink()
        );

        log.info("Recruiter contact sent recruiterId={} candidateSlug={} type={} notificationId={} emailSent={}",
            recruiter.getId(), candidateSlug, request.contactType(), notification.getId(), emailSent);

        return new RecruiterContactResponse(true, notification.getId(), emailSent,
            "Contact delivered to candidate inbox" + (emailSent ? " and email." : "."));
    }
}
