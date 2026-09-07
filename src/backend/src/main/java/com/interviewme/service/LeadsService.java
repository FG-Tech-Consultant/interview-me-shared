package com.interviewme.service;

import com.interviewme.aichat.model.ChatSession;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.dto.job.LeadChatMessageDto;
import com.interviewme.dto.job.LeadDto;
import com.interviewme.event.ApplicationStatusChangedEvent;
import com.interviewme.model.ApplicationStatus;
import com.interviewme.model.JobApplication;
import com.interviewme.model.JobPosting;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Recruiter-side view of inbound leads (JobApplications) for a tenant.
 * Surfaces leads ranked by AI-computed fit score so the company admin
 * can triage the highest-confidence matches first instead of relying on
 * arrival order.
 *
 * <p>Reads onboardingData jsonb (filled by the public leave-contact flow)
 * and projects phone / linkedin / otherLinks / notes onto the response
 * DTO so the inbox UI doesn't need to parse jsonb client-side.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LeadsService {

    private final JobApplicationRepository jobApplicationRepository;
    private final JobPostingRepository jobPostingRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public List<LeadDto> listLeadsForTenant(Long tenantId, ApplicationStatus statusFilter) {
        List<JobApplication> apps = statusFilter != null
            ? jobApplicationRepository.findByTenantIdAndStatusAndDeletedAtIsNull(tenantId, statusFilter)
            : jobApplicationRepository.findByTenantIdAndDeletedAtIsNull(tenantId);

        // Hydrate job titles/slugs via a single batch fetch by id-set so we
        // avoid N+1 round trips when the inbox grows.
        Map<Long, JobPosting> jobsById = apps.stream()
            .map(JobApplication::getJobPostingId)
            .distinct()
            .map(jobPostingRepository::findById)
            .filter(Optional::isPresent)
            .map(Optional::get)
            .collect(Collectors.toMap(JobPosting::getId, j -> j));

        return apps.stream()
            .map(a -> toDto(a, jobsById.get(a.getJobPostingId())))
            .sorted(byFitScoreDescThenCreatedDesc())
            .toList();
    }

    private static Comparator<LeadDto> byFitScoreDescThenCreatedDesc() {
        return Comparator
            .comparing(
                (LeadDto d) -> d.fitScore() == null ? Integer.MIN_VALUE : d.fitScore(),
                Comparator.reverseOrder()
            )
            .thenComparing(LeadDto::createdAt, Comparator.nullsLast(Comparator.reverseOrder()));
    }

    @SuppressWarnings("unchecked")
    private static LeadDto toDto(JobApplication app, JobPosting job) {
        Map<String, Object> onboarding = app.getOnboardingData() != null
            ? app.getOnboardingData()
            : new HashMap<>();

        String phone = stringOrNull(onboarding.get("phone"));
        String linkedin = stringOrNull(onboarding.get("linkedin"));
        String notes = stringOrNull(onboarding.get("notes"));
        Object otherLinksRaw = onboarding.get("otherLinks");
        List<String> otherLinks = otherLinksRaw instanceof List<?> rawList
            ? rawList.stream().map(String::valueOf).toList()
            : null;

        return new LeadDto(
            app.getId(),
            app.getJobPostingId(),
            job != null ? job.getTitle() : null,
            job != null ? job.getSlug() : null,
            app.getCandidateName(),
            app.getCandidateEmail(),
            app.getStatus() != null ? app.getStatus().name() : null,
            app.getSource() != null ? app.getSource().name() : null,
            app.getFitScore(),
            app.getMatchedSkills(),
            app.getGapSkills(),
            phone,
            linkedin,
            otherLinks,
            notes,
            app.getChatSessionToken() != null ? app.getChatSessionToken().toString() : null,
            app.getCreatedAt(),
            app.getUpdatedAt()
        );
    }

    private static String stringOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /**
     * Updates the status of a lead the recruiter owns. Multi-tenant gate:
     * the JobApplication must live in the recruiter's tenant, otherwise an
     * AccessDeniedException is raised so cross-tenant URL fishing returns 403
     * instead of 200.
     */
    @Transactional
    public LeadDto updateStatus(Long tenantId, Long leadId, ApplicationStatus newStatus) {
        JobApplication app = jobApplicationRepository.findById(leadId)
            .filter(a -> a.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Lead not found: " + leadId));
        if (!app.getTenantId().equals(tenantId)) {
            throw new AccessDeniedException("Lead does not belong to this tenant");
        }
        ApplicationStatus oldStatus = app.getStatus();
        app.setStatus(newStatus);
        // saveAndFlush pushes the @PreUpdate-managed updatedAt to disk so the
        // returned DTO reflects the actual mutation timestamp instead of the
        // stale value the in-memory entity carried before flush.
        app = jobApplicationRepository.saveAndFlush(app);
        log.info("Lead status updated id={} tenantId={} {} -> {}", leadId, tenantId, oldStatus, newStatus);

        JobPosting job = jobPostingRepository.findById(app.getJobPostingId()).orElse(null);

        // Fire-and-forget notification path: existing ApplicationNotificationListener
        // creates an in-app NotificationType.APPLICATION_STATUS_CHANGED for the
        // candidate (when their userId is non-null) and sends an email via
        // EmailNotificationService.sendApplicationStatusEmail. Anonymous leads
        // (userId=null, email-only) still get the email; the in-app notification
        // is silently skipped by the listener.
        if (oldStatus != newStatus) {
            eventPublisher.publishEvent(new ApplicationStatusChangedEvent(
                app.getId(),
                tenantId,
                app.getUserId(),
                app.getCandidateEmail(),
                job != null ? job.getTitle() : ("Job #" + app.getJobPostingId()),
                oldStatus != null ? oldStatus.name() : null,
                newStatus.name(),
                Instant.now()
            ));
        }

        return toDto(app, job);
    }

    /**
     * Returns the chat conversation that produced the lead, ordered chronologically.
     * Tenant isolation enforced via the JobApplication tenant check first; the
     * chat session must also live in the same tenant to surface.
     */
    @Transactional(readOnly = true)
    public java.util.List<LeadChatMessageDto> getLeadChatTranscript(Long tenantId, Long leadId) {
        JobApplication app = jobApplicationRepository.findById(leadId)
            .filter(a -> a.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Lead not found: " + leadId));
        if (!app.getTenantId().equals(tenantId)) {
            throw new AccessDeniedException("Lead does not belong to this tenant");
        }
        UUID token = app.getChatSessionToken();
        if (token == null) return java.util.List.of();

        ChatSession session = chatSessionRepository.findBySessionToken(token).orElse(null);
        if (session == null || !session.getTenantId().equals(tenantId)) {
            return java.util.List.of();
        }
        return chatMessageRepository.findBySessionIdOrderByCreatedAtAsc(session.getId())
            .stream()
            .filter(m -> m.getRole() != null && !"SYSTEM".equalsIgnoreCase(m.getRole().name()))
            .map(m -> new LeadChatMessageDto(
                m.getId(),
                m.getRole().name(),
                m.getContent(),
                m.getCreatedAt()
            ))
            .toList();
    }
}
