package com.interviewme.dto.publicprofile;

import java.util.List;
import java.util.Map;

public record PublicProfileResponse(
    String slug,
    String fullName,
    String headline,
    String summary,
    String location,
    List<String> languages,
    Map<String, String> professionalLinks,
    List<PublicSkillResponse> skills,
    List<PublicJobResponse> jobs,
    List<PublicEducationResponse> education,
    SeoMetadata seo,
    String agentName
) {
    /**
     * Convenience constructor preserving the pre-Wave-27 11-arg signature so
     * existing tests that pass {@code null} for the SEO trailing arg keep
     * compiling. Defaults agentName to null.
     */
    public PublicProfileResponse(
        String slug,
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        Map<String, String> professionalLinks,
        List<PublicSkillResponse> skills,
        List<PublicJobResponse> jobs,
        List<PublicEducationResponse> education,
        SeoMetadata seo
    ) {
        this(slug, fullName, headline, summary, location, languages,
             professionalLinks, skills, jobs, education, seo, null);
    }
}
