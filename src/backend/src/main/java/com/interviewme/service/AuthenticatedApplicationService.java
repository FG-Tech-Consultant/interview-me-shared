package com.interviewme.service;

import com.interviewme.dto.job.JobApplicationResponse;
import com.interviewme.model.ApplicationSource;
import com.interviewme.model.ApplicationStatus;
import com.interviewme.model.JobApplication;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.ProfileRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthenticatedApplicationService {

    private final JobPostingRepository jobPostingRepository;
    private final JobApplicationRepository jobApplicationRepository;
    private final ProfileRepository profileRepository;

    /**
     * Lets an already-authenticated user apply to a job by slug. Used by the
     * `?applyTo=:slug` query-param flow on /login and /register so candidates
     * who clicked Apply on a public job page complete their application
     * automatically after sign-in. Idempotent: if the user already applied
     * to this job, returns the existing application with `alreadyExisted=true`.
     */
    @Transactional
    public JobApplicationResponse applyToJob(User user, String slug) {
        JobPosting job = jobPostingRepository
            .findBySlugAndStatusAndDeletedAtIsNull(slug, JobPostingStatus.ACTIVE)
            .orElseThrow(() -> new EntityNotFoundException(
                "Active job posting not found for slug=" + slug));

        // Dedup: same email + same job. The repository query is candidate-email-
        // based because anonymous (chatbot) flows don't always have userId; for
        // an authenticated apply we still match on email so an "applied via
        // chatbot, then signed up later" flow doesn't double-count.
        return jobApplicationRepository
            .findByEmailAndJobPosting(user.getEmail(), job.getId())
            .map(existing -> toResponse(existing, job, true))
            .orElseGet(() -> createApplication(user, job));
    }

    private JobApplicationResponse createApplication(User user, JobPosting job) {
        Profile profile = profileRepository
            .findByUserIdAndDeletedAtIsNull(user.getId())
            .orElse(null);

        String candidateName = profile != null && profile.getFullName() != null
            ? profile.getFullName()
            : user.getEmail();

        JobApplication app = new JobApplication();
        app.setTenantId(job.getTenantId());
        app.setJobPostingId(job.getId());
        app.setUserId(user.getId());
        app.setCandidateName(candidateName);
        app.setCandidateEmail(user.getEmail());
        app.setStatus(ApplicationStatus.SUBMITTED);
        app.setSource(ApplicationSource.DIRECT);
        app = jobApplicationRepository.save(app);

        log.info("Authenticated apply userId={} jobSlug={} applicationId={}",
            user.getId(), job.getSlug(), app.getId());

        return toResponse(app, job, false);
    }

    private JobApplicationResponse toResponse(JobApplication app, JobPosting job, boolean alreadyExisted) {
        return new JobApplicationResponse(
            app.getId(),
            job.getId(),
            job.getSlug(),
            job.getTitle(),
            app.getStatus().name(),
            app.getSource().name(),
            alreadyExisted,
            app.getCreatedAt()
        );
    }
}
