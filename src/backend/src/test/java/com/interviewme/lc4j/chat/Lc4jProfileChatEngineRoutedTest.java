package com.interviewme.lc4j.chat;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.lc4j.byok.ByokModelCache;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.memory.ChatMessageMemoryStore;
import com.interviewme.aichat.lc4j.memory.ProfileChatMemoryProvider;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.Provider;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.ProviderInfo;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.lc4j.routing.RoutingChatModel;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import com.interviewme.service.TenantSettingsService;
import com.interviewme.service.chat.ProfileChatOutcome;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.service.chat.ProfileChatTurn;
import com.interviewme.service.chat.ProfilePromptFacts;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-045 — the engine over the REAL routing stack of this branch (LlmRouterService facade →
 * RoutingChatModel → a scripted LangChain4j provider model / the FakeChatModel chaos harness, with
 * the usage listener), so the AiServices request, the attribution and the usage row are observed
 * end to end. Synthetic data only.
 */
class Lc4jProfileChatEngineRoutedTest {

    private static final long TENANT = 1L;
    private static final ProfilePromptFacts ALPHA =
            new ProfilePromptFacts("Candidate Alpha", "Engineer", null, null, List.of());

    /** A provider model answering from a script and recording what it received (and the open context). */
    static final class ScriptedProvider implements ChatModel {
        final Deque<Object> script = new ArrayDeque<>();
        final List<ChatRequest> requests = new ArrayList<>();
        final List<String> kinds = new ArrayList<>();
        private final List<ChatModelListener> listeners;

        ScriptedProvider(List<ChatModelListener> listeners) {
            this.listeners = listeners;
        }

        @Override
        public List<ChatModelListener> listeners() {
            return listeners;
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            requests.add(request);
            kinds.add(LlmCallContext.current() == null ? null : LlmCallContext.current().requestKind());
            Object next = script.pollFirst();
            if (next instanceof RuntimeException e) throw e;
            return ChatResponse.builder().aiMessage(AiMessage.from((String) next))
                    .tokenUsage(new TokenUsage(100, 20, 120)).build();
        }
    }

    private LlmUsageTrackingService tracking;
    private ApplicationEventPublisher events;
    private ScriptedProvider provider;
    private Lc4jProfileChatEngine engine;
    private RagService rag;

    @BeforeEach
    void setUp() {
        tracking = mock(LlmUsageTrackingService.class);
        events = mock(ApplicationEventPublisher.class);
        UsageTrackingChatModelListener listener = new UsageTrackingChatModelListener(tracking);
        provider = new ScriptedProvider(List.of(listener));
        AiProperties ai = new AiProperties();
        ai.setDefaultProvider("primary");
        ChatModelRegistry registry = new ChatModelRegistry(List.of(
                new Provider(new ProviderInfo("primary", "http://primary.invalid/v1", "m1"), provider)));
        RoutingChatModel routing = new RoutingChatModel(registry, ai, events, new FakeChatModel(List.of(listener)),
                4, 1000L);
        LlmRouterService router = new LlmRouterService(registry, ai, new ByokModelCache(listener), routing);

        rag = mock(RagService.class);
        when(rag.retrieveContext(anyLong(), anyString(), any(), any())).thenReturn("--- SKILL ---\nKafka {{x}}");
        TenantSettingsService settings = mock(TenantSettingsService.class);
        when(settings.getAiProvider(TENANT)).thenReturn(Optional.empty());
        when(settings.getAiChatModel(TENANT)).thenReturn(Optional.empty());
        engine = new Lc4jProfileChatEngine(rag, router, settings,
                new ProfileChatMemoryProvider(new ChatMessageMemoryStore(mock(ChatMessageRepository.class), ai)),
                ProfileChatPromptAssembler.fromJson(null));
    }

    @AfterEach
    void clear() {
        FakeLlmHolder.clear();
    }

    private static ProfileChatTurn turn(String question) {
        return new ProfileChatTurn(TENANT, 7L, ALPHA, 99L, question, null, RagOptions.defaults(), true, Set.of(), null);
    }

    @Test
    void providerReceivesTheAiServicesRequestAndUsageIsTracked() {
        provider.script.add("Kafka pipelines.");

        ProfileChatOutcome out = engine.answer(turn("What does {{Alpha}} build?"), new RagTrace(), null);

        assertThat(out.completion().response().content()).isEqualTo("Kafka pipelines.");
        assertThat(out.completion().response().provider()).isEqualTo("primary");
        assertThat(out.completion().response().model()).isEqualTo("m1");
        assertThat(out.completion().request().systemPrompt()).isEqualTo(out.systemPrompt());
        ChatRequest sent = provider.requests.get(0);
        assertThat(sent.messages()).containsExactly(
                SystemMessage.from(out.systemPrompt()), UserMessage.from("What does {{Alpha}} build?"));
        assertThat(out.systemPrompt()).contains("--- SKILL ---\nKafka {{x}}");
        assertThat(provider.kinds).containsExactly("PROFILE_CHAT");
        verify(tracking).track(eq(TENANT), eq(7L), eq(LlmSource.PLATFORM_PROXY), eq("primary"), eq("m1"),
                eq("PROFILE_CHAT"), any(LlmResponse.class), anyLong());
    }

    @Test
    void chaosFakeAnswersInPlaceOfTheProviderAndStillTracksUsage() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        ProfileChatOutcome out = engine.answer(turn("What does Alpha build?"), new RagTrace(), null);

        assertThat(out.completion().response().content()).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(out.completion().response().provider()).isEqualTo("primary");
        assertThat(provider.requests).isEmpty();
        verify(tracking).track(eq(TENANT), eq(7L), eq(LlmSource.PLATFORM_PROXY), eq("primary"), eq("m1"),
                eq("PROFILE_CHAT"), any(LlmResponse.class), anyLong());
    }

    @Test
    void chaosUnavailableDegradesWithoutAlerting() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        ProfileChatOutcome out = engine.answer(turn("What does Alpha build?"), new RagTrace(), null);

        assertThat(out.degraded()).isTrue();
        verify(events, never()).publishEvent(any());
        verify(tracking, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void providerFailureDegradesAndAlerts() {
        provider.script.add(new RuntimeException("connection reset"));

        ProfileChatOutcome out = engine.answer(turn("What does Alpha build?"), new RagTrace(), null);

        assertThat(out.degraded()).isTrue();
        assertThat(out.failure()).isNotNull();
        verify(events).publishEvent(any(Object.class));
    }
}
