package com.interviewme.contract;

import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.service.RagService;
import com.interviewme.contract.support.RagFixtures;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

import static com.interviewme.contract.ContractCorpus.ALPHA;
import static com.interviewme.contract.ContractCorpus.BETA;
import static com.interviewme.contract.ContractCorpus.QUESTION;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 REQ-006 / REQ-007 — retrieval for one tenant never returns another tenant's
 * content, JOB_POSTING documents never reach candidate chat, and an empty retrieval
 * yields the fixed sentinel {@code "No specific information available."}.
 *
 * <p>Runs through the {@link RagService} facade for the strategies the visitor and the
 * test-mode console use (SIMPLE, HYBRID, HYBRID_RERANK, HYBRID_GRAPH_RERANK and the
 * default pipeline).
 */
class RagTenantIsolationContractTest {

    static final String EMPTY = "No specific information available.";

    @ParameterizedTest
    @EnumSource(value = RagStrategy.class, names = {"SIMPLE", "HYBRID", "HYBRID_RERANK", "HYBRID_GRAPH_RERANK"})
    void alphaSeesOnlyAlpha(RagStrategy strategy) {
        RagService rag = RagFixtures.ragService(ContractCorpus.twoTenants());

        String context = rag.retrieveWithStrategy(ALPHA, QUESTION, strategy);

        assertThat(context).contains("marker-alpha-skill");
        assertThat(context).doesNotContain("marker-beta", "Candidate Beta", "beta-gadgets");
        assertThat(context).doesNotContain("posting");
    }

    @ParameterizedTest
    @EnumSource(value = RagStrategy.class, names = {"SIMPLE", "HYBRID", "HYBRID_RERANK", "HYBRID_GRAPH_RERANK"})
    void betaSeesOnlyBeta(RagStrategy strategy) {
        RagService rag = RagFixtures.ragService(ContractCorpus.twoTenants());

        String context = rag.retrieveWithStrategy(BETA, QUESTION, strategy);

        assertThat(context).contains("marker-beta-skill");
        assertThat(context).doesNotContain("marker-alpha", "Candidate Alpha", "acme-widgets");
        assertThat(context).doesNotContain("posting");
    }

    @Test
    void defaultPipeline_isTenantScopedAndExcludesJobPostings() {
        RagService rag = RagFixtures.ragService(ContractCorpus.twoTenants());

        String alpha = rag.retrieveContext(ALPHA, QUESTION);
        String beta = rag.retrieveContext(BETA, QUESTION);

        assertThat(alpha).contains("marker-alpha-skill").doesNotContain("marker-beta", "posting");
        assertThat(beta).contains("marker-beta-skill").doesNotContain("marker-alpha", "posting");
    }

    @Test
    void hybridLanes_findTheLexicalOnlyDocumentOfTheSameTenant() {
        RagService rag = RagFixtures.ragService(ContractCorpus.twoTenants());

        String context = rag.retrieveWithStrategy(ALPHA, "Kafka platform team", RagStrategy.HYBRID);

        assertThat(context).contains("marker-alpha-job").doesNotContain("marker-beta-job");
    }

    @Test
    void contextBlocksAreLabelledWithTheirContentType() {
        RagService rag = RagFixtures.ragService(ContractCorpus.twoTenants());

        String context = rag.retrieveWithStrategy(ALPHA, QUESTION, RagStrategy.SIMPLE);

        assertThat(context).startsWith("--- SKILL ---\n");
    }

    @ParameterizedTest
    @EnumSource(value = RagStrategy.class, names = {"SIMPLE", "HYBRID", "HYBRID_RERANK", "HYBRID_GRAPH_RERANK"})
    void tenantWithoutContent_getsTheEmptySentinel(RagStrategy strategy) {
        RagService rag = RagFixtures.ragService(ContractCorpus.betaOnly());

        assertThat(rag.retrieveWithStrategy(ALPHA, QUESTION, strategy)).isEqualTo(EMPTY);
    }

    @Test
    void tenantWithoutContent_defaultPipeline_getsTheEmptySentinel() {
        RagService rag = RagFixtures.ragService(ContractCorpus.betaOnly());

        assertThat(rag.retrieveContext(ALPHA, QUESTION)).isEqualTo(EMPTY);
    }
}
