package com.interviewme.aichat.lc4j.embedding;

import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 053 L-013 — the Nomic task prefix reaches the model; the port adapter stays raw. */
class NomicPrefixEmbeddingModelTest {

    @Test
    void queryRole_prefixesSearchQuery() {
        FakeEmbeddingModel fake = new FakeEmbeddingModel();

        float[] v = NomicPrefixEmbeddingModel.query(fake).embed("what does Candidate Alpha build?").content().vector();

        assertThat(fake.seenTexts()).containsExactly("search_query: what does Candidate Alpha build?");
        assertThat(v).containsExactly(FakeEmbeddingModel.vector("search_query: what does Candidate Alpha build?"));
    }

    @Test
    void documentRole_prefixesSearchDocument_forBatches_andKeepsMetadata() {
        FakeEmbeddingModel fake = new FakeEmbeddingModel();
        NomicPrefixEmbeddingModel model = NomicPrefixEmbeddingModel.document(fake);

        var result = model.embedAll(List.of(
                TextSegment.from("acme-widgets project", Metadata.from("tenant_id", "1")),
                TextSegment.from("Candidate Beta skills")));

        assertThat(result.content()).hasSize(2);
        assertThat(fake.seenTexts()).containsExactly("search_document: acme-widgets project",
                "search_document: Candidate Beta skills");
        assertThat(model.dimension()).isEqualTo(768);
    }

    @Test
    void portAdapter_isARawPassthrough() {
        FakeEmbeddingModel fake = new FakeEmbeddingModel();
        EmbeddingClientPortAdapter port = new EmbeddingClientPortAdapter(fake);

        float[] one = port.embed("search_query: caller-added prefix");
        List<float[]> batch = port.embedBatch(List.of("a", "b"));

        assertThat(fake.seenTexts()).containsExactly("search_query: caller-added prefix", "a", "b");
        assertThat(one).containsExactly(FakeEmbeddingModel.vector("search_query: caller-added prefix"));
        assertThat(batch).hasSize(2);
    }
}
