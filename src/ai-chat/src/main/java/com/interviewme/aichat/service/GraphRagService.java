package com.interviewme.aichat.service;

import com.ladybugdb.Connection;
import com.ladybugdb.FlatTuple;
import com.ladybugdb.QueryResult;
import com.ladybugdb.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Graph RAG: enriches retrieval results with graph context from LadybugDB.
 * Traverses skill relationships (SIMILAR_TO, BELONGS_TO) to add related
 * context that pure text retrieval would miss.
 *
 * <p>{@link QueryResult}, {@link FlatTuple} and {@link Value} are thin handles over
 * native memory owned by the LadybugDB buffer pool — they are NOT reclaimed by the
 * JVM GC. Every one of them must be closed (try-with-resources). Leaving them open
 * leaked ~7 MB per chat turn (≈40 results per turn) and OOM-killed PROD at ~60
 * sessions on 2026-09-25; the growth is invisible to heap metrics and to NMT.
 */
@Service
@Slf4j
public class GraphRagService {

    private static final int MAX_GRAPH_HOPS = 2;
    private static final int MAX_RELATED_SKILLS = 10;

    private final Connection graphConnection;

    public GraphRagService(Connection graphConnection) {
        this.graphConnection = graphConnection;
    }

    public synchronized GraphContext enrichWithGraphContext(String query, List<String> retrievedTexts) {
        Set<String> mentionedSkills = findMentionedSkills(query, retrievedTexts);

        if (mentionedSkills.isEmpty()) {
            return GraphContext.EMPTY;
        }

        Map<String, List<RelatedSkill>> relatedBySkill = new LinkedHashMap<>();
        Set<String> domains = new LinkedHashSet<>();

        try {
            for (String skillName : mentionedSkills) {
                List<RelatedSkill> related = findRelatedSkills(skillName);
                if (!related.isEmpty()) {
                    relatedBySkill.put(skillName, related);
                }

                String domain = findDomain(skillName);
                if (domain != null) {
                    domains.add(domain);
                }
            }
        } catch (Exception e) {
            log.warn("Graph context enrichment failed: {}", e.getMessage());
            return GraphContext.EMPTY;
        }

        log.info("Graph RAG: mentionedSkills={} relatedSkills={} domains={}",
            mentionedSkills.size(),
            relatedBySkill.values().stream().mapToInt(List::size).sum(),
            domains.size());

        return new GraphContext(mentionedSkills, relatedBySkill, domains);
    }

    public String buildGraphContextString(GraphContext ctx) {
        if (ctx == null || ctx.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder("--- Graph Context ---\n");

        if (!ctx.domains.isEmpty()) {
            sb.append("Relevant domains: ").append(String.join(", ", ctx.domains)).append("\n");
        }

        for (Map.Entry<String, List<RelatedSkill>> entry : ctx.relatedBySkill.entrySet()) {
            sb.append("Skills related to '").append(entry.getKey()).append("': ");
            sb.append(entry.getValue().stream()
                .map(r -> r.name + " (similarity: " + String.format("%.2f", r.weight) + ")")
                .collect(Collectors.joining(", ")));
            sb.append("\n");
        }

        return sb.toString();
    }

    private Set<String> findMentionedSkills(String query, List<String> texts) {
        Set<String> mentioned = new LinkedHashSet<>();
        String combined = query + " " + String.join(" ", texts);
        String lowerCombined = combined.toLowerCase();

        try (QueryResult result = graphConnection.query("MATCH (s:Skill) WHERE s.isActive = true RETURN s.name AS name")) {
            while (result.hasNext()) {
                String skillName = columnAsString(result, 0);
                if (skillName != null && lowerCombined.contains(skillName.toLowerCase())) {
                    mentioned.add(skillName);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to find mentioned skills: {}", e.getMessage());
        }

        return mentioned;
    }

    private List<RelatedSkill> findRelatedSkills(String skillName) {
        List<RelatedSkill> related = new ArrayList<>();
        String escaped = skillName.replace("'", "\\'");
        try (QueryResult result = graphConnection.query(
                ("MATCH (s:Skill {name: '%s'})-[r:SIMILAR_TO*1..%d]-(related:Skill) " +
                 "WHERE related.isActive = true AND related.name <> '%s' " +
                 "RETURN DISTINCT related.name AS name, min(r.weight) AS weight " +
                 "ORDER BY weight DESC LIMIT %d")
                        .formatted(escaped, MAX_GRAPH_HOPS, escaped, MAX_RELATED_SKILLS))) {

            while (result.hasNext()) {
                try (FlatTuple row = result.getNext();
                     Value name = row.getValue(0);
                     Value weight = row.getValue(1)) {
                    related.add(new RelatedSkill(
                        name.getValue().toString(),
                        ((Number) weight.getValue()).doubleValue()
                    ));
                }
            }
        } catch (Exception e) {
            log.debug("Failed to find related skills for '{}': {}", skillName, e.getMessage());
        }
        return related;
    }

    private String findDomain(String skillName) {
        String escaped = skillName.replace("'", "\\'");
        try (QueryResult result = graphConnection.query(
                "MATCH (s:Skill {name: '%s'})-[:BELONGS_TO]->(d:Domain) RETURN d.name AS domain"
                        .formatted(escaped))) {
            if (result.hasNext()) {
                return columnAsString(result, 0);
            }
        } catch (Exception e) {
            log.debug("Failed to find domain for '{}': {}", skillName, e.getMessage());
        }
        return null;
    }

    /** Reads column {@code idx} of the next row as a String, releasing the native row and value. */
    private static String columnAsString(QueryResult result, int idx) {
        try (FlatTuple row = result.getNext(); Value value = row.getValue(idx)) {
            Object v = value.getValue();
            return v == null ? null : v.toString();
        }
    }

    public record RelatedSkill(String name, double weight) {}

    public record GraphContext(
        Set<String> mentionedSkills,
        Map<String, List<RelatedSkill>> relatedBySkill,
        Set<String> domains
    ) {
        static final GraphContext EMPTY = new GraphContext(Set.of(), Map.of(), Set.of());

        boolean isEmpty() {
            return mentionedSkills.isEmpty() && relatedBySkill.isEmpty() && domains.isEmpty();
        }
    }
}
