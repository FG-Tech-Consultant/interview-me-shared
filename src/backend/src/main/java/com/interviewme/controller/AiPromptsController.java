package com.interviewme.controller;

import com.interviewme.config.AiPromptsFeatureProperties;
import com.interviewme.dto.aiprompt.AiPromptDetailDto;
import com.interviewme.dto.aiprompt.AiPromptSlotDto;
import com.interviewme.dto.aiprompt.SaveAiPromptRequest;
import com.interviewme.model.AiPromptOverride;
import com.interviewme.model.AiPromptSlot;
import com.interviewme.model.User;
import com.interviewme.service.AiPromptDefaults;
import com.interviewme.service.AiPromptResolverService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

/**
 * Wave 35 / Spec 033 — admin REST surface for tenant-editable AI prompts.
 *
 * <p>All endpoints require {@code COMPANY_ADMIN}. Tenant scoping is enforced
 * by reading {@code tenantId} from the authenticated principal — never from
 * a query/path/body parameter.
 *
 * <p><b>Premium feature gate (2026-05-06):</b> the admin UI is hidden behind
 * {@code interviewme.features.ai-prompts-override.enabled} (default
 * {@code false}). When the flag is off every endpoint returns 403 with body
 * {@code {"code":"feature_disabled"}}. The controller, resolver, and prompt
 * defaults remain registered so flipping the flag on is the only change
 * needed to expose the surface to a paying tenant later.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>GET / — list all slots + customized status</li>
 *   <li>GET /{slot} — fetch default + (if exists) override</li>
 *   <li>PUT /{slot} — save override (validates length + required tags)</li>
 *   <li>DELETE /{slot} — reset to platform default</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/ai-prompts")
@RequiredArgsConstructor
@Slf4j
public class AiPromptsController {

    private final AiPromptResolverService resolver;
    private final AiPromptsFeatureProperties featureProperties;

    /**
     * Premium-feature gate. Throws 403 with a stable body
     * {@code {"code":"feature_disabled"}} so the frontend can distinguish a
     * disabled-feature 403 from a missing-role 403.
     */
    private void assertFeatureEnabled() {
        if (!featureProperties.isEnabled()) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "feature_disabled");
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleFeatureDisabled(ResponseStatusException ex) {
        if (ex.getStatusCode() == HttpStatus.FORBIDDEN
                && "feature_disabled".equals(ex.getReason())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("code", "feature_disabled"));
        }
        // Re-throw anything else so the global handler in sboot can map it.
        throw ex;
    }

    @GetMapping
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<List<AiPromptSlotDto>> list(Authentication authentication) {
        assertFeatureEnabled();
        User user = (User) authentication.getPrincipal();
        Long tenantId = user.getTenantId();
        List<AiPromptOverride> overrides = resolver.listOverrides(tenantId);

        List<AiPromptSlotDto> response = java.util.Arrays.stream(AiPromptSlot.values())
            .map(slot -> {
                AiPromptOverride override = overrides.stream()
                    .filter(o -> o.getSlotId() == slot)
                    .findFirst()
                    .orElse(null);
                return new AiPromptSlotDto(
                    slot,
                    override != null,
                    override != null ? override.getUpdatedAt() : null,
                    override != null ? override.getPromptText().length() : 0
                );
            })
            .toList();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{slot}")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<AiPromptDetailDto> get(
            Authentication authentication,
            @PathVariable AiPromptSlot slot) {
        assertFeatureEnabled();
        User user = (User) authentication.getPrincipal();
        AiPromptOverride override = resolver.findOverride(user.getTenantId(), slot).orElse(null);
        return ResponseEntity.ok(new AiPromptDetailDto(
            slot,
            AiPromptDefaults.defaultFor(slot),
            override != null ? override.getPromptText() : null,
            override != null ? override.getUpdatedAt() : null,
            override != null ? override.getUpdatedBy() : null
        ));
    }

    @PutMapping("/{slot}")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<AiPromptDetailDto> save(
            Authentication authentication,
            @PathVariable AiPromptSlot slot,
            @Valid @RequestBody SaveAiPromptRequest request) {
        assertFeatureEnabled();
        User user = (User) authentication.getPrincipal();
        AiPromptOverride saved = resolver.saveOverride(
            user.getTenantId(), user.getId(), slot, request.promptText());
        return ResponseEntity.ok(new AiPromptDetailDto(
            slot,
            AiPromptDefaults.defaultFor(slot),
            saved.getPromptText(),
            saved.getUpdatedAt(),
            saved.getUpdatedBy()
        ));
    }

    @DeleteMapping("/{slot}")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<Void> reset(
            Authentication authentication,
            @PathVariable AiPromptSlot slot) {
        assertFeatureEnabled();
        User user = (User) authentication.getPrincipal();
        resolver.deleteOverride(user.getTenantId(), slot);
        return ResponseEntity.noContent().build();
    }
}
