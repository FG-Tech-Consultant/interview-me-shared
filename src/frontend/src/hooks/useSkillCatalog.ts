import { useQuery } from '@tanstack/react-query';
import { skillsApi } from '../api/skillsApi';
import { useState, useEffect } from 'react';

const CATALOG_KEYS = {
  all: ['skillCatalog'] as const,
  search: (query: string) => [...CATALOG_KEYS.all, 'search', query] as const,
  taxonomy: ['skills-taxonomy'] as const,
};

export const useSkillCatalogSearch = (query: string) => {
  const [debouncedQuery, setDebouncedQuery] = useState(query);

  useEffect(() => {
    const timer = setTimeout(() => {
      setDebouncedQuery(query);
    }, 300);
    return () => clearTimeout(timer);
  }, [query]);

  return useQuery({
    queryKey: CATALOG_KEYS.search(debouncedQuery),
    queryFn: () => skillsApi.searchCatalog(debouncedQuery),
    enabled: debouncedQuery.length >= 2,
    staleTime: 30 * 1000,
  });
};

/**
 * Full curated skill taxonomy (active only, ordered by name). Backed by the
 * first-party endpoint <code>GET /api/v1/skills/taxonomy</code> which mirrors
 * the public MCP taxonomy without requiring an OAuth scope. The taxonomy
 * rarely changes, so we keep it in cache for 5 minutes.
 *
 * Used to populate the candidate-side skills tag Autocomplete (PM feedback
 * 2026-05-06 #3). The "Only my skills" toggle filters the option list at the
 * component layer using the user's existing skill names.
 */
export const useSkillsTaxonomy = () => {
  return useQuery({
    queryKey: CATALOG_KEYS.taxonomy,
    queryFn: () => skillsApi.getTaxonomy(),
    staleTime: 5 * 60 * 1000,
  });
};
