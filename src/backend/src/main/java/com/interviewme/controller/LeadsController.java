package com.interviewme.controller;

import com.interviewme.dto.job.LeadChatMessageDto;
import com.interviewme.dto.job.LeadDto;
import com.interviewme.dto.job.UpdateLeadStatusRequest;
import com.interviewme.model.ApplicationStatus;
import com.interviewme.model.User;
import com.interviewme.service.LeadsService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/leads")
@RequiredArgsConstructor
@Slf4j
public class LeadsController {

    private final LeadsService leadsService;

    /**
     * GET /api/v1/leads — list inbound leads for the authenticated company.
     * Optional `status` query param filters by ApplicationStatus.
     * Sorted by fitScore desc, then createdAt desc.
     */
    @GetMapping
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<List<LeadDto>> listLeads(
            Authentication authentication,
            @RequestParam(required = false) String status) {
        User user = (User) authentication.getPrincipal();
        ApplicationStatus statusFilter = parseStatus(status);
        log.info("Listing leads tenantId={} status={}", user.getTenantId(), statusFilter);
        return ResponseEntity.ok(leadsService.listLeadsForTenant(user.getTenantId(), statusFilter));
    }

    /**
     * PATCH /api/v1/leads/{id}/status — recruiter moves a lead through the
     * triage pipeline (SUBMITTED -> UNDER_REVIEW -> SHORTLISTED / REJECTED).
     */
    @PatchMapping("/{id}/status")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<LeadDto> updateStatus(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody UpdateLeadStatusRequest request) {
        User user = (User) authentication.getPrincipal();
        try {
            return ResponseEntity.ok(leadsService.updateStatus(user.getTenantId(), id, request.status()));
        } catch (EntityNotFoundException e) {
            return ResponseEntity.notFound().build();
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
    }

    /**
     * GET /api/v1/leads/{id}/chat — full chat transcript that produced the
     * lead's fit score, ordered chronologically. Empty list if the lead has
     * no chat session attached or the session lives in another tenant.
     */
    @GetMapping("/{id}/chat")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<List<LeadChatMessageDto>> getTranscript(
            Authentication authentication,
            @PathVariable Long id) {
        User user = (User) authentication.getPrincipal();
        try {
            return ResponseEntity.ok(leadsService.getLeadChatTranscript(user.getTenantId(), id));
        } catch (EntityNotFoundException e) {
            return ResponseEntity.notFound().build();
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
    }

    private static ApplicationStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return ApplicationStatus.valueOf(raw.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
