package com.interviewme.aichat.springai.fake;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FakeEmbeddingModelTest {

    private final FakeEmbeddingModel model = new FakeEmbeddingModel();

    @Test
    void deterministic768dUnitVector() {
        float[] a = model.embed("Candidate Alpha builds widgets");
        float[] b = model.embed("Candidate Alpha builds widgets");

        assertThat(a).hasSize(768).containsExactly(b);
        double norm = 0;
        for (float x : a) norm += x * x;
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(model.dimensions()).isEqualTo(768);
    }

    @Test
    void differentTextsGiveDifferentVectors_andBatchMatchesSingle() {
        List<float[]> batch = model.embed(List.of("alpha", "beta"));

        assertThat(batch.get(0)).containsExactly(model.embed("alpha"));
        assertThat(batch.get(1)).containsExactly(model.embed("beta"));
        assertThat(batch.get(0)).isNotEqualTo(batch.get(1));
    }

    @Test
    void goldenComponents_lockTheCrossBranchAlgorithm() {
        // Golden values of SHA-256 counter mode (seed = SHA-256(text); block k = SHA-256(seed || int32be(k));
        // byte/127.5 - 1; L2-normalised). The LangChain4j branch's FakeEmbeddingModel must produce the same.
        org.assertj.core.data.Offset<Float> eps = org.assertj.core.data.Offset.offset(1e-6f);
        float[] empty = FakeEmbeddingModel.vector("");
        assertThat(empty[0]).isCloseTo(0.041575170f, eps);
        assertThat(empty[1]).isCloseTo(0.031617045f, eps);
        assertThat(empty[767]).isCloseTo(0.003734297f, eps);
        float[] alpha = FakeEmbeddingModel.vector("Candidate Alpha");
        assertThat(alpha[0]).isCloseTo(0.017739951f, eps);
        assertThat(alpha[1]).isCloseTo(0.047387541f, eps);
        assertThat(alpha[767]).isCloseTo(0.053705879f, eps);
        assertThat(FakeEmbeddingModel.vector(null)).containsExactly(empty);
    }
}
