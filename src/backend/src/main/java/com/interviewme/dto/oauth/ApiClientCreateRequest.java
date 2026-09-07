package com.interviewme.dto.oauth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record ApiClientCreateRequest(
    @NotBlank @Size(max = 160) String name,
    @NotEmpty Set<String> scopes
) {}
