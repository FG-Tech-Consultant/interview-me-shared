package com.interviewme.dto.publicapi;

import java.util.List;

/**
 * Single skill entry in the public taxonomy. Aliases are normalized variants
 * an external agent may have learned from another taxonomy (e.g. LinkedIn,
 * ESCO) and need to map onto our canonical name before calling
 * <code>candidates:search</code>.
 */
public record SkillTaxonomyEntry(
    String canonicalName,
    String category,
    List<String> aliases
) {}
