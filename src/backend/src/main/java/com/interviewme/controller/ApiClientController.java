package com.interviewme.controller;

import com.interviewme.dto.oauth.ApiClientCreateRequest;
import com.interviewme.dto.oauth.ApiClientCreatedResponse;
import com.interviewme.dto.oauth.ApiClientResponse;
import com.interviewme.model.User;
import com.interviewme.service.ApiClientService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/api-clients")
@RequiredArgsConstructor
public class ApiClientController {

    private final ApiClientService apiClientService;

    @GetMapping
    @PreAuthorize("hasAnyRole('USER','COMPANY_ADMIN','ADMIN')")
    public ResponseEntity<List<ApiClientResponse>> list(Authentication authentication) {
        return ResponseEntity.ok(apiClientService.list((User) authentication.getPrincipal()));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('USER','COMPANY_ADMIN','ADMIN')")
    public ResponseEntity<ApiClientCreatedResponse> create(
            Authentication authentication,
            @Valid @RequestBody ApiClientCreateRequest request) {
        ApiClientCreatedResponse response = apiClientService.create((User) authentication.getPrincipal(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('USER','COMPANY_ADMIN','ADMIN')")
    public ResponseEntity<Void> revoke(Authentication authentication, @PathVariable Long id) {
        apiClientService.revoke((User) authentication.getPrincipal(), id);
        return ResponseEntity.noContent().build();
    }
}
