package com.interviewme.controller.admin;

import com.interviewme.model.User;
import com.interviewme.moderation.profanity.ProfanityWhitelistService;
import com.interviewme.moderation.profanity.model.ProfanityWhitelist;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Admin-only management of the platform-global profanity allowlist. Used
 * to permanently bypass the ProfanityChecker for legitimate strings that
 * would otherwise trip Levenshtein-1 (e.g. surnames colliding with profanity
 * in another language). Every add / delete is audit-logged via the service.
 */
@RestController
@RequestMapping("/api/admin/profanity/whitelist")
@RequiredArgsConstructor
@Slf4j
public class ProfanityWhitelistController {

    private final ProfanityWhitelistService service;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @AuthenticationPrincipal User user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (user == null || !"ADMIN".equals(user.getRole())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<ProfanityWhitelist> rows = service.list(pageable);
        List<Map<String, Object>> items = rows.getContent().stream()
            .map(e -> Map.<String, Object>of(
                "id", e.getId(),
                "term", e.getTerm(),
                "addedByUserId", e.getAddedByUserId(),
                "addedAt", e.getAddedAt() == null ? "" : e.getAddedAt().toString(),
                "reason", e.getReason() == null ? "" : e.getReason()
            ))
            .toList();
        return ResponseEntity.ok(Map.of(
            "items", items,
            "page", rows.getNumber(),
            "size", rows.getSize(),
            "totalElements", rows.getTotalElements(),
            "totalPages", rows.getTotalPages()
        ));
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> add(
            @AuthenticationPrincipal User user,
            @RequestBody Map<String, String> body) {
        if (user == null || !"ADMIN".equals(user.getRole())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String term = body.get("term");
        String reason = body.get("reason");
        ProfanityWhitelist saved = service.add(term, reason, user.getId());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
            "id", saved.getId(),
            "term", saved.getTerm(),
            "addedByUserId", saved.getAddedByUserId(),
            "addedAt", saved.getAddedAt() == null ? "" : saved.getAddedAt().toString(),
            "reason", saved.getReason() == null ? "" : saved.getReason()
        ));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal User user,
            @PathVariable Long id) {
        if (user == null || !"ADMIN".equals(user.getRole())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        service.delete(id, user.getId());
        return ResponseEntity.noContent().build();
    }
}
