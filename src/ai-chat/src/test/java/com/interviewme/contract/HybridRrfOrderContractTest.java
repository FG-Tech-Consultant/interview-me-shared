package com.interviewme.contract;

import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.service.RagService;
import com.interviewme.contract.support.RagFixtures;
import org.junit.jupiter.api.Test;

import static com.interviewme.contract.ContractCorpus.ALPHA;
import static com.interviewme.contract.ContractCorpus.BETA;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 REQ-006 — hybrid retrieval fuses its four lanes (lexical chunks, lexical
 * content rows, vector chunks, vector content rows) with Reciprocal Rank Fusion (k=60),
 * breaks score ties by lane order (lexical before vector, chunks before content rows,
 * first-seen first), collapses rows of the same source document ({@code type:contentId}),
 * expands a child chunk to its parent's text, and renders
 * {@code "--- TYPE ---\n<text>\n\n"} blocks in that order.
 *
 * <p>The expected ordering is derived in {@link ContractCorpus#rrfLanes()}.
 */
class HybridRrfOrderContractTest {

    @Test
    void hybrid_rendersTheFusedOrder() {
        RagService rag = RagFixtures.ragServiceWithLanes(ALPHA, ContractCorpus.rrfLanes());

        String context = rag.retrieveWithStrategy(ALPHA, "anything", RagStrategy.HYBRID);

        assertThat(context).isEqualTo(ContractCorpus.rrfExpectedContext());
    }

    @Test
    void hybridRerank_withTheRerankModelDown_keepsTheFusedOrder() {
        RagService rag = RagFixtures.ragServiceWithLanes(ALPHA, ContractCorpus.rrfLanes());

        String context = rag.retrieveWithStrategy(ALPHA, "anything", RagStrategy.HYBRID_RERANK);

        assertThat(context).isEqualTo(ContractCorpus.rrfExpectedContext());
    }

    @Test
    void lanesOfAnotherTenantAreNeverUsed() {
        RagService rag = RagFixtures.ragServiceWithLanes(ALPHA, ContractCorpus.rrfLanes());

        assertThat(rag.retrieveWithStrategy(BETA, "anything", RagStrategy.HYBRID))
                .isEqualTo(RagTenantIsolationContractTest.EMPTY);
    }
}
