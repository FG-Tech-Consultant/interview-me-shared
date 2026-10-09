package com.interviewme.aichat.springai.embedding;

import com.interviewme.aichat.springai.fake.FakeEmbeddingModel;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NomicPrefixTest {

    @Test
    void queryAndDocumentPrefixes() {
        assertThat(NomicPrefix.query("who is Candidate Alpha")).isEqualTo("search_query: who is Candidate Alpha");
        assertThat(NomicPrefix.document("Candidate Alpha builds widgets"))
                .isEqualTo("search_document: Candidate Alpha builds widgets");
    }

    @Test
    void idempotent_andNullSafe() {
        assertThat(NomicPrefix.query(NomicPrefix.query("x"))).isEqualTo("search_query: x");
        assertThat(NomicPrefix.document(null)).isEqualTo("search_document: ");
    }

    @Test
    void portAdapter_isARawPassthrough() {
        List<String> seen = new ArrayList<>();
        FakeEmbeddingModel fake = new FakeEmbeddingModel();
        EmbeddingModel recording = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                seen.addAll(request.getInstructions());
                return fake.call(request);
            }

            @Override
            public float[] embed(org.springframework.ai.document.Document document) {
                return fake.embed(document);
            }
        };
        EmbeddingClientPortAdapter adapter = new EmbeddingClientPortAdapter(recording);

        float[] one = adapter.embed("search_query: alpha");
        List<float[]> many = adapter.embedBatch(List.of("a", "b"));

        assertThat(seen).containsExactly("search_query: alpha", "a", "b");
        assertThat(one).containsExactly(FakeEmbeddingModel.vector("search_query: alpha"));
        assertThat(many).hasSize(2);
    }
}
