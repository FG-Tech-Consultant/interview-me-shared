package com.interviewme.service;

import com.interviewme.dto.job.LeaveContactRequest;
import com.interviewme.dto.job.LeaveContactResponse;
import com.interviewme.model.ApplicationSource;
import com.interviewme.model.ApplicationStatus;
import com.interviewme.model.JobApplication;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;

/**
 * Anonymous "leave my contact" flow for the public JobFit chat. Lets a
 * candidate skip the registration funnel and drop name/email/phone/linkedin
 * directly into the recruiter's pipeline as a {@link JobApplication}.
 *
 * <p>The persisted record carries the latest fit score the AI computed
 * during the JobFit interview unconditionally — the recruiter always wants
 * the fit signal even if the candidate didn't run an explicit fit analysis
 * (per Fernando 2026-05-06).
 *
 * <p>The chat session token (transcript reference) is gated behind the
 * candidate's {@code shareConversation} consent. When the candidate opts
 * out, only contact + fit score are persisted; the transcript reference is
 * dropped so the recruiter cannot replay the conversation.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PublicJobLeaveContactService {

    private final JobPostingRepository jobPostingRepository;
    private final JobApplicationRepository jobApplicationRepository;

    @Transactional
    public LeaveContactResponse leaveContact(String slug, LeaveContactRequest request) {
        JobPosting job = jobPostingRepository
            .findBySlugAndStatusAndDeletedAtIsNull(slug, JobPostingStatus.ACTIVE)
            .orElseThrow(() -> new EntityNotFoundException(
                "Active job not found for slug=" + slug));

        return jobApplicationRepository
            .findByEmailAndJobPosting(request.email(), job.getId())
            .map(existing -> updateExisting(existing, request))
            .orElseGet(() -> createNew(job, request));
    }

    private LeaveContactResponse createNew(JobPosting job, LeaveContactRequest request) {
        boolean shareConversation = request.shareConversationOrDefault();
        JobApplication app = new JobApplication();
        app.setTenantId(job.getTenantId());
        app.setJobPostingId(job.getId());
        app.setUserId(null);
        app.setCandidateName(request.name());
        app.setCandidateEmail(request.email());
        app.setStatus(ApplicationStatus.SUBMITTED);
        app.setSource(ApplicationSource.CHATBOT);
        // Fit score always lands on the lead when present — independent of
        // the share-conversation flag.
        app.setFitScore(request.fitScore());
        // Transcript reference only when the candidate consented.
        app.setChatSessionToken(shareConversation ? request.chatSessionToken() : null);
        app.setOnboardingData(buildOnboardingData(request, shareConversation));
        app = jobApplicationRepository.save(app);

        log.info(
            "Public leave-contact created applicationId={} jobSlug={} email={} fitScore={} share={}",
            app.getId(), job.getSlug(), request.email(), request.fitScore(), shareConversation);

        return new LeaveContactResponse(true, app.getId(), false,
            "Contact saved. The hiring team has your details.");
    }

    private LeaveContactResponse updateExisting(JobApplication existing, LeaveContactRequest request) {
        boolean shareConversation = request.shareConversationOrDefault();
        // Refresh the lead's contact data; do NOT rewind status if recruiter
        // already moved it (e.g. UNDER_REVIEW). Just update contact-side fields.
        existing.setCandidateName(request.name());
        if (request.fitScore() != null) {
            existing.setFitScore(request.fitScore());
        }
        // Only attach the transcript ref if the candidate is sharing this time.
        // Don't wipe a previously-shared token if they now opt out — the
        // recruiter already has it. The flag is forward-looking consent.
        if (shareConversation && request.chatSessionToken() != null) {
            existing.setChatSessionToken(request.chatSessionToken());
        }
        Map<String, Object> data = existing.getOnboardingData() != null
            ? new HashMap<>(existing.getOnboardingData())
            : new HashMap<>();
        data.putAll(buildOnboardingData(request, shareConversation));
        existing.setOnboardingData(data);
        existing = jobApplicationRepository.save(existing);

        log.info("Public leave-contact updated applicationId={} jobSlug={} email={} share={}",
            existing.getId(), existing.getJobPostingId(), request.email(), shareConversation);

        return new LeaveContactResponse(true, existing.getId(), true,
            "Contact updated.");
    }

    private static Map<String, Object> buildOnboardingData(
            LeaveContactRequest request, boolean shareConversation) {
        Map<String, Object> data = new HashMap<>();
        if (request.phone() != null && !request.phone().isBlank()) {
            data.put("phone", request.phone());
        }
        if (request.linkedin() != null && !request.linkedin().isBlank()) {
            data.put("linkedin", request.linkedin());
        }
        if (request.otherLinks() != null && !request.otherLinks().isEmpty()) {
            data.put("otherLinks", request.otherLinks());
        }
        if (request.notes() != null && !request.notes().isBlank()) {
            data.put("notes", request.notes());
        }
        // Persist the consent decision so the recruiter UI can render
        // "candidate opted out of sharing transcript" instead of just an
        // empty chat panel.
        data.put("shareConversation", shareConversation);
        return data;
    }
}
