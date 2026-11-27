package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.HybridRetrievalService.RetrievedDocument;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 043 — the mutable collector populates a size-bounded DTO. */
class RagTraceTest {

    private RetrievedDocument doc(long id, String text, int bm25, int vector) {
        ContentEmbedding ce = new ContentEmbedding();
        ce.setId(id);
        ce.setContentType(ContentType.values()[0]);
        ce.setContentId(id);
        ce.setContentText(text);
        RetrievedDocument d = RetrievedDocument.fromContentEmbedding(ce);
        d.addBm25Rank(bm25);
        d.addVectorRank(vector);
        d.computeRrfScore(60);
        return d;
    }

    @Test
    void populatesStagesAndScores() {
        RagTrace trace = new RagTrace();
        trace.setStrategy("ADVANCED_FULL");
        trace.setResolvedPath("ADVANCED_FULL");
        trace.setMultiQueryVariants(List.of("q1", "q2"));
        trace.setHyde(true, "hypothetical answer");
        trace.setPreRerank(List.of(doc(1, "alpha", 1, 2)));
        trace.setPostRerank(List.of(doc(1, "alpha", 1, 2)));
        trace.setCompression(1000, 400, "raw context", "compressed");
        trace.setHistory(List.of(new LlmChatMessage("user", "hi")));
        trace.setFinalPrompt("SYSTEM PROMPT", new RagTraceDto.TokenBreakdown(10, 20, 5, 3));
        trace.setLlm("openai", "claude-sonnet-4", 1234L, 100, 50, 150, 130, true, "the answer");
        trace.setCost(new CostEstimate(new BigDecimal("0.001"), new BigDecimal("0.002"),
            new BigDecimal("0.003"), "claude-sonnet-4", false));
        trace.addWarning("emptyRetrieval");

        RagTraceDto dto = trace.toDto();

        assertThat(dto.strategy()).isEqualTo("ADVANCED_FULL");
        assertThat(dto.multiQueryVariants()).containsExactly("q1", "q2");
        assertThat(dto.hydeUsed()).isTrue();
        assertThat(dto.hydeText()).isEqualTo("hypothetical answer");
        assertThat(dto.preRerank()).hasSize(1);
        RagTraceDto.DocRef ref = dto.preRerank().get(0);
        assertThat(ref.bm25Rank()).isEqualTo(1);
        assertThat(ref.vectorRank()).isEqualTo(2);
        assertThat(ref.rrfScore()).isNotNull();
        assertThat(dto.compression().beforeChars()).isEqualTo(1000);
        assertThat(dto.compression().afterText()).isEqualTo("compressed");
        assertThat(dto.finalPrompt().chars()).isEqualTo("SYSTEM PROMPT".length());
        assertThat(dto.finalPrompt().tokens()).isEqualTo(30); // system(10)+context(20) only
        assertThat(dto.llm().estInputTokens()).isEqualTo(130);
        assertThat(dto.llm().answer()).isEqualTo("the answer");
        assertThat(dto.ref()).isNull();
        assertThat(dto.cost().totalUsd()).isEqualByComparingTo("0.003");
        assertThat(dto.warnings()).contains("emptyRetrieval");
        assertThat(dto.truncated()).isFalse();
    }

    @Test
    void truncatesLongSnippetAndFlagsTruncated() {
        RagTrace trace = new RagTrace();
        trace.setPreRerank(List.of(doc(1, "x".repeat(5000), 1, 1)));
        // bounded=true (UI) truncates; full persistence keeps everything.
        RagTraceDto dto = trace.toDto(true);
        assertThat(dto.truncated()).isTrue();
        assertThat(dto.preRerank().get(0).snippet().length()).isLessThan(5000);
        RagTraceDto full = trace.toDto(false);
        assertThat(full.truncated()).isFalse();
        assertThat(full.preRerank().get(0).snippet().length()).isEqualTo(5000);
    }

    @Test
    void emptyTraceDefaultsToDefaultStrategyNoTruncation() {
        RagTraceDto dto = new RagTrace().toDto();
        assertThat(dto.strategy()).isEqualTo("DEFAULT");
        assertThat(dto.truncated()).isFalse();
        assertThat(dto.finalPrompt()).isNull();
        assertThat(dto.llm()).isNull();
    }
}
