package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagasEvaluationService;
import com.interviewme.aichat.springai.query.HydeQueryTransformer;
import com.interviewme.aichat.springai.query.QueryExpanders;
import com.interviewme.aichat.springai.query.routing.ContentTypeRoutingDocumentRetriever;
import com.interviewme.aichat.springai.rerank.CompressionPostProcessor;
import com.interviewme.aichat.springai.rerank.LlmRerankPostProcessor;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.DocumentChunkVectorStore;
import com.interviewme.aichat.springai.retrieval.HybridDocumentRetriever;
import com.interviewme.aichat.springai.retrieval.QueryEmbedder;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-028 — wiring for the Spring AI RAG tests: the real components over
 * caller-supplied repositories, embedding model and chat model. The router is a mock whose
 * {@code chatClient(..)} / {@code chatClientBuilder()} hand out plain {@link ChatClient}s over
 * the given chat model (gate / usage tracking are the router's own tests).
 */
public final class RagTestKit {

    public final AiProperties props;
    public final LlmRouterService router;
    public final QueryEmbedder embedder;
    public final ContentEmbeddingVectorStore contentStore;
    public final DocumentChunkVectorStore chunkStore;
    public final RagSideCalls calls;
    public final HybridDocumentRetriever hybrid;
    public final LlmRerankPostProcessor rerank;
    public final QueryExpanders expanders;
    public final HydeQueryTransformer hyde;
    public final GraphContextPostProcessor graph;
    public final CompressionPostProcessor compression;
    public final ContentTypeRoutingDocumentRetriever routing;
    public final SystemPromptQueryAugmenter augmenter = new SystemPromptQueryAugmenter();
    public final SpringAiRagPipeline pipeline;

    public RagTestKit(ContentEmbeddingRepository ceRepo, DocumentChunkRepository chunkRepo,
                      EmbeddingModel embeddingModel, ChatModel chatModel, AiProperties props) {
        this.props = props;
        this.router = mock(LlmRouterService.class);
        when(router.defaultProviderLabel()).thenReturn("contract/contract-model");
        when(router.providerLabel(nullable(String.class))).thenReturn("contract/contract-model");
        when(router.hasProvider(nullable(String.class))).thenReturn(false);
        when(router.chatClient(nullable(String.class), nullable(String.class)))
                .thenAnswer(inv -> ChatClient.builder(chatModel).build());
        when(router.chatClientBuilder()).thenAnswer(inv -> ChatClient.builder(chatModel));

        GraphRagService graphService = mock(GraphRagService.class);
        when(graphService.enrichWithGraphContext(anyString(), anyList()))
                .thenReturn(new GraphRagService.GraphContext(Set.of(), Map.of(), Set.of()));
        when(graphService.buildGraphContextString(any())).thenReturn("");

        this.embedder = new QueryEmbedder(embeddingModel);
        this.contentStore = new ContentEmbeddingVectorStore(ceRepo, embedder);
        this.chunkStore = new DocumentChunkVectorStore(chunkRepo, embedder);
        this.calls = new RagSideCalls(router, props);
        this.hybrid = new HybridDocumentRetriever(chunkRepo, chunkStore, contentStore, embedder, props);
        this.rerank = new LlmRerankPostProcessor(calls, router, props);
        this.expanders = new QueryExpanders(calls);
        this.hyde = new HydeQueryTransformer(calls, embedder);
        this.graph = new GraphContextPostProcessor(graphService);
        this.compression = new CompressionPostProcessor(calls);
        this.routing = new ContentTypeRoutingDocumentRetriever(contentStore, embedder, props, chatModel);
        this.pipeline = new SpringAiRagPipeline(props, router, embedder, contentStore, chunkStore, hybrid, rerank,
                expanders, hyde, graph, compression, routing, augmenter);
    }

    public RagService ragService() {
        return new RagService(pipeline, mock(RagasEvaluationService.class));
    }

    public AdvisorRegistry advisorRegistry() {
        return new AdvisorRegistry(props, router, hybrid, contentStore, chunkStore, rerank, graph, compression,
                expanders, routing, augmenter);
    }

    /** A chat model scripted by a function of the prompt; records every prompt it receives. */
    public static final class ScriptedChatModel implements ChatModel {

        public final List<Prompt> prompts = new ArrayList<>();
        private final Function<Prompt, String> script;

        public ScriptedChatModel(Function<Prompt, String> script) {
            this.script = script;
        }

        public static ScriptedChatModel replying(String text) {
            return new ScriptedChatModel(p -> text);
        }

        public static ScriptedChatModel failing() {
            return new ScriptedChatModel(p -> {
                throw new com.interviewme.aichat.exception.LlmUnavailableException("AI service temporarily unavailable");
            });
        }

        @Override
        public synchronized ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage(script.apply(prompt)))));
        }
    }
}
