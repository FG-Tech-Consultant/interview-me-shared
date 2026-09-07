package com.interviewme.dto.publiccompany;

import com.interviewme.dto.job.JobPostingDto;

import java.util.List;

public record PublicCompanyResponse(
    String slug,
    String name,
    String website,
    String sector,
    String size,
    String description,
    String logoUrl,
    String country,
    String city,
    List<String> countries,
    List<JobPostingDto> activeJobs,
    String brandColor,
    String heroImageUrl,
    String tagline,
    String agentName
) {}
