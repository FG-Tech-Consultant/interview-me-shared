package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.fake.FakeEmbeddingModel;
import com.interviewme.aichat.lc4j.ingestion.ContentIngestor;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouter;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouterConfig;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.ChunkingService;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagasEvaluationService;
import dev.langchain4j.model.embedding.EmbeddingModel;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static com.interviewme.aichat.lc4j.rag.Lc4jRagFakes.router;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spec 053 L-028 — the RAG beans wire up (no DataSource: repositories are mocks): with an
 * embedding model and {@code ai.ollama.base-url} the QUERY_ROUTING router exists; without them the
 * pipeline still starts (lexical-only hybrid, SIMPLE sentinel) and no router bean is created.
 */
class Lc4jRagWiringTest {

    private final ApplicationContextRunner base = new ApplicationContextRunner()
            .withBean(AiProperties.class, () -> {
                // what binding ai.ollama.base-url gives the real app (only read when the property is set)
                AiProperties p = new AiProperties();
                p.getOllama().setBaseUrl("http://ollama.invalid:11434");
                return p;
            })
            .withBean(ContentEmbeddingRepository.class, () -> mock(ContentEmbeddingRepository.class))
            .withBean(DocumentChunkRepository.class, () -> mock(DocumentChunkRepository.class))
            .withBean(GraphRagService.class, () -> mock(GraphRagService.class))
            .withBean(RagasEvaluationService.class, () -> mock(RagasEvaluationService.class))
            .withBean(com.interviewme.aichat.service.LlmRouterService.class,
                    () -> router(Lc4jRagFakes.RecordingChatModel.failing()))
            .withUserConfiguration(ContentEmbeddingStore.class, DocumentChunkStore.class, ContentIngestor.class,
                    ProfileQueryRouterConfig.class, LangChain4jRagPipeline.class, RagService.class,
                    EmbeddingService.class, ChunkingService.class);

    @Test
    void withEmbeddingModelAndOllama_everythingIncludingTheQueryRouterIsWired() {
        base.withBean(EmbeddingModel.class, FakeEmbeddingModel::new)
                .withPropertyValues("ai.ollama.base-url=http://ollama.invalid:11434")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).hasSingleBean(RagService.class).hasSingleBean(EmbeddingService.class)
                            .hasSingleBean(ChunkingService.class);
                    assertThat(ctx.getBeanProvider(ProfileQueryRouter.class).getIfAvailable()).isNotNull();
                    assertThat(ctx.getBean(LangChain4jRagPipeline.class).registry().queryRouting()).isNotNull();
                    assertThat(ctx.getBean(ContentIngestor.class).canEmbedContent()).isTrue();
                });
    }

    @Test
    void withoutEmbeddingModel_theContextStartsWithoutRouterAndContentIngestion() {
        base.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).doesNotHaveBean(ProfileQueryRouter.class);
            assertThat(ctx.getBean(LangChain4jRagPipeline.class).registry().queryRouting()).isNull();
            assertThat(ctx.getBean(ContentIngestor.class).canEmbedContent()).isFalse();
        });
    }
}
