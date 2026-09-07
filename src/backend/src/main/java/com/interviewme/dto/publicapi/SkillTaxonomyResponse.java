package com.interviewme.dto.publicapi;

import java.util.List;

/**
 * Public skill taxonomy response for MCP <code>get_skill_taxonomy</code>.
 * Cacheable (1h Cache-Control) — taxonomy is global and doesn't change between
 * tenants. See ADR-007 EP-5.
 */
public record SkillTaxonomyResponse(
    List<SkillTaxonomyEntry> skills
) {}
