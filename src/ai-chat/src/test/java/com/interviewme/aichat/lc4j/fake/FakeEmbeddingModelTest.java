package com.interviewme.aichat.lc4j.fake;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FakeEmbeddingModelTest {

    @Test
    void deterministicUnitVectorOf768() {
        FakeEmbeddingModel model = new FakeEmbeddingModel();

        float[] a = model.embed("Candidate Alpha builds widgets").content().vector();
        float[] again = model.embed("Candidate Alpha builds widgets").content().vector();
        float[] other = model.embed("Candidate Beta writes docs").content().vector();

        assertThat(a).hasSize(768).containsExactly(again);
        assertThat(other).isNotEqualTo(a);
        double norm = 0;
        for (float x : a) norm += x * x;
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-4));
        assertThat(model.dimension()).isEqualTo(768);
        assertThat(model.seenTexts()).containsExactly("Candidate Alpha builds widgets",
                "Candidate Alpha builds widgets", "Candidate Beta writes docs");
    }
}
