package com.interviewme.contract;

import com.interviewme.aichat.model.ContentType;

import java.util.List;

/**
 * Spec 053 REQ-006 / REQ-007 — synthetic retrieval data for the RAG contract tests.
 *
 * <p>Two tenants with deliberately overlapping texts (same skills, same wording), each
 * text carrying a unique marker so a leak is visible in the assembled context:
 * <ul>
 *   <li>tenant {@link #ALPHA} (1) — "Candidate Alpha", acme-widgets;</li>
 *   <li>tenant {@link #BETA} (2) — "Candidate Beta", beta-gadgets.</li>
 * </ul>
 * Each tenant also owns a {@link ContentType#JOB_POSTING} document that matches the test
 * question better than anything else; it must never reach candidate chat.
 *
 * <p>Byte-identical on every branch. How a {@link Doc} is materialised into the stores
 * (content_embedding row, document_chunk row, framework segment...) is the fixture's job.
 */
public record ContractCorpus(List<Doc> docs) {

    public static final long ALPHA = 1L;
    public static final long BETA = 2L;

    /** The question the isolation tests ask (shares words with every document). */
    public static final String QUESTION = "Kafka streaming pipelines";

    /**
     * One indexed document.
     *
     * @param id        unique row id (also used as the chunk id when the fixture chunks it)
     * @param tenantId  owning tenant
     * @param type      content type
     * @param contentId id of the source entity
     * @param text      the indexed text
     */
    public record Doc(long id, long tenantId, ContentType type, long contentId, String text) {
    }

    public static ContractCorpus twoTenants() {
        return new ContractCorpus(List.of(
                new Doc(1, ALPHA, ContentType.SKILL, 101,
                        "Candidate Alpha builds Kafka streaming pipelines at acme-widgets. marker-alpha-skill"),
                new Doc(2, ALPHA, ContentType.JOB, 102,
                        "Candidate Alpha led the Kafka platform team at acme-widgets. marker-alpha-job"),
                new Doc(3, ALPHA, ContentType.JOB_POSTING, 103,
                        "Kafka streaming pipelines Kafka streaming pipelines. marker-alpha-posting"),
                new Doc(4, BETA, ContentType.SKILL, 201,
                        "Candidate Beta builds Kafka streaming pipelines at beta-gadgets. marker-beta-skill"),
                new Doc(5, BETA, ContentType.JOB, 202,
                        "Candidate Beta led the Kafka platform team at beta-gadgets. marker-beta-job"),
                new Doc(6, BETA, ContentType.JOB_POSTING, 203,
                        "Kafka streaming pipelines Kafka streaming pipelines. marker-beta-posting")
        ));
    }

    /** Only tenant Beta has content (tenant Alpha retrieves nothing). */
    public static ContractCorpus betaOnly() {
        return new ContractCorpus(twoTenants().docs().stream().filter(d -> d.tenantId() == BETA).toList());
    }

    // ── fixed retrieval lanes for the RRF ordering contract ─────────────────

    /**
     * One row returned by a retrieval lane.
     *
     * @param id            row id (chunk id for chunk lanes, content_embedding id for content lanes)
     * @param type          content type
     * @param contentId     source entity id
     * @param text          row text
     * @param parentChunkId parent chunk (chunk lanes only), or null
     */
    public record LaneHit(long id, ContentType type, long contentId, String text, Long parentChunkId) {
    }

    /**
     * The four lanes of hybrid retrieval, each already in its own rank order, plus the
     * parent chunks referenced by {@code parentChunkId}.
     */
    public record Lanes(List<LaneHit> lexicalChunks, List<LaneHit> lexicalContents,
                        List<LaneHit> vectorChunks, List<LaneHit> vectorContents,
                        List<LaneHit> parentChunks) {
    }

    /**
     * Fixed 4-lane fixture for tenant {@link #ALPHA}. With RRF k=60:
     * <pre>
     *   e1 STORY:40      lexContent#1 + vecContent#1  = 1/61 + 1/61
     *   c2 JOB:20        lexChunk#2   + vecChunk#1    = 1/62 + 1/61
     *   c1 SKILL:10      lexChunk#1   + vecChunk#3    = 1/61 + 1/63
     *   c4 EDUCATION:50  vecChunk#2                   = 1/62   (tie with e2; chunk lane first)
     *   e2 LANGUAGE:60   vecContent#2                 = 1/62
     *   c3 PROJECT:30    lexChunk#3                   = 1/63
     *   c5 SKILL:10      lexChunk#4                   = 1/64   (same source as c1 → deduplicated)
     * </pre>
     * c4 has a parent chunk, so its context text is the parent's text.
     */
    public static Lanes rrfLanes() {
        LaneHit c1 = new LaneHit(11, ContentType.SKILL, 10, "rrf-c1 Kafka skill slice", null);
        LaneHit c2 = new LaneHit(12, ContentType.JOB, 20, "rrf-c2 platform team lead", null);
        LaneHit c3 = new LaneHit(13, ContentType.PROJECT, 30, "rrf-c3 widget ledger project", null);
        LaneHit c4 = new LaneHit(14, ContentType.EDUCATION, 50, "rrf-c4 child slice", 19L);
        LaneHit c5 = new LaneHit(15, ContentType.SKILL, 10, "rrf-c5 second Kafka skill slice", null);
        LaneHit parent = new LaneHit(19, ContentType.EDUCATION, 50, "rrf-c4-parent full education entry", null);
        LaneHit e1 = new LaneHit(21, ContentType.STORY, 40, "rrf-e1 incident story", null);
        LaneHit e2 = new LaneHit(22, ContentType.LANGUAGE, 60, "rrf-e2 languages", null);
        return new Lanes(
                List.of(c1, c2, c3, c5),
                List.of(e1),
                List.of(c2, c4, c1),
                List.of(e1, e2),
                List.of(parent));
    }

    /** The context {@link #rrfLanes()} must produce, in RRF order. */
    public static String rrfExpectedContext() {
        return "--- STORY ---\nrrf-e1 incident story\n\n"
                + "--- JOB ---\nrrf-c2 platform team lead\n\n"
                + "--- SKILL ---\nrrf-c1 Kafka skill slice\n\n"
                + "--- EDUCATION ---\nrrf-c4-parent full education entry\n\n"
                + "--- LANGUAGE ---\nrrf-e2 languages\n\n"
                + "--- PROJECT ---\nrrf-c3 widget ledger project\n\n";
    }
}
