package com.interviewme.contract.support;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.lc4j.memory.ChatMessageMemoryStore;
import com.interviewme.aichat.lc4j.memory.ProfileChatMemoryProvider;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.lc4j.chat.Lc4jProfileChatEngine;
import com.interviewme.service.TenantSettingsService;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatPromptAssembler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 C-010 — PER-BRANCH fixture (owner on the impl branches: WP-PROMPT).
 *
 * <p>Builds the branch's real {@link ProfileChatEngine} and {@link ProfileChatPromptAssembler}
 * with only the edges scripted:
 * <ul>
 *   <li>retrieval returns a fixed context string for any question (and records the
 *       question it was asked);</li>
 *   <li>the chat model answers from a script, one answer per call, and records the exact
 *       system prompt and message list it received; an answer equal to {@link #LLM_DOWN}
 *       makes that call fail (LLM unavailable);</li>
 *   <li>chat history is read from the given {@link ChatMessageRepository} (the contract
 *       tests pass an in-memory one shared with {@code ChatService});</li>
 *   <li>the tenant has no AI provider/model preference; {@code ai.*} settings are the
 *       defaults.</li>
 * </ul>
 *
 * <p>The public API is part of the contract and must stay the same on every branch.
 *
 * <p>impl/langchain4j: {@link Lc4jProfileChatEngine} (AiServices assistant, LangChain4j input /
 * output guardrails, read-only chat memory over the given repository) over a {@link RagService}
 * mock and an {@link LlmRouterService} mock scripted at {@code completeWithRequestAudited} — the
 * facade call the engine's per-turn {@code ChatModel} delegates to, so what is recorded is exactly
 * the request LangChain4j built.
 */
public final class EngineFixtures {

    /** Scripted answer meaning "this LLM call fails". */
    public static final String LLM_DOWN = "\u0000LLM_DOWN";

    /** Provider / model reported by the scripted chat model. */
    public static final String PROVIDER = "contract";
    public static final String MODEL = "contract-model";

    private EngineFixtures() {
    }

    /** One LLM call as the chat model received it. */
    public record LlmCall(Long tenantId, Long userId, String requestKind, String systemPrompt,
                          List<LlmChatMessage> messages) {

        /** Content of the last {@code user} message sent. */
        public String lastUserMessage() {
            for (int i = messages.size() - 1; i >= 0; i--) {
                if ("user".equals(messages.get(i).role())) return messages.get(i).content();
            }
            return null;
        }
    }

    /** The engine plus what it sent to its edges. */
    public static final class Harness {
        private final ProfileChatEngine engine;
        private final ProfileChatPromptAssembler assembler;
        private final List<LlmCall> llmCalls;
        private final List<String> retrievalQueries;

        Harness(ProfileChatEngine engine, ProfileChatPromptAssembler assembler, List<LlmCall> llmCalls,
                List<String> retrievalQueries) {
            this.engine = engine;
            this.assembler = assembler;
            this.llmCalls = llmCalls;
            this.retrievalQueries = retrievalQueries;
        }

        public ProfileChatEngine engine() {
            return engine;
        }

        public ProfileChatPromptAssembler assembler() {
            return assembler;
        }

        public List<LlmCall> llmCalls() {
            return new ArrayList<>(llmCalls);
        }

        public List<String> retrievalQueries() {
            return new ArrayList<>(retrievalQueries);
        }
    }

    /** The branch's prompt assembler over the given raw {@code rag-instructions.json} (null = not loaded). */
    public static ProfileChatPromptAssembler promptAssembler(String instructionsJson) {
        return ProfileChatPromptAssembler.fromJson(instructionsJson);
    }

    /**
     * @param instructionsJson raw {@code rag-instructions.json}
     * @param messages         chat history store
     * @param retrievedContext what retrieval returns for every question
     * @param answers          scripted model answers, in call order ({@link #LLM_DOWN} = that call fails)
     */
    public static Harness engine(String instructionsJson, ChatMessageRepository messages, String retrievedContext,
                                 String... answers) {
        ProfileChatPromptAssembler assembler = promptAssembler(instructionsJson);
        List<String> queries = new CopyOnWriteArrayList<>();
        List<LlmCall> calls = new CopyOnWriteArrayList<>();
        Deque<String> script = new ArrayDeque<>(List.of(answers));

        RagService rag = mock(RagService.class);
        when(rag.retrieveContext(nullable(Long.class), nullable(String.class), any(RagTrace.class), any(RagOptions.class)))
                .thenAnswer(inv -> {
                    queries.add(inv.getArgument(1));
                    return retrievedContext;
                });
        when(rag.retrieveWithStrategy(nullable(Long.class), nullable(String.class), any(RagStrategy.class),
                any(RagTrace.class), any(RagOptions.class)))
                .thenAnswer(inv -> {
                    queries.add(inv.getArgument(1));
                    return retrievedContext;
                });

        LlmRouterService router = mock(LlmRouterService.class);
        when(router.completeWithRequestAudited(nullable(Long.class), nullable(Long.class), nullable(String.class),
                nullable(String.class), nullable(String.class), nullable(String.class), any()))
                .thenAnswer(inv -> {
                    Long tenantId = inv.getArgument(0);
                    Long userId = inv.getArgument(1);
                    String kind = inv.getArgument(2);
                    String system = inv.getArgument(5);
                    List<LlmChatMessage> history = List.copyOf(inv.<List<LlmChatMessage>>getArgument(6));
                    calls.add(new LlmCall(tenantId, userId, kind, system, history));
                    String answer;
                    synchronized (script) {
                        answer = script.isEmpty() ? "" : script.pollFirst();
                    }
                    if (LLM_DOWN.equals(answer)) {
                        throw new LlmUnavailableException("AI service temporarily unavailable");
                    }
                    return new LlmCompletionResult(
                            new LlmRequest(system, history, 800, 0.3, null, kind, userId, tenantId),
                            new LlmResponse(answer, 120, 30, 150, PROVIDER, MODEL, 5L),
                            LlmSource.PLATFORM_PROXY);
                });

        TenantSettingsService settings = mock(TenantSettingsService.class);
        when(settings.getAiProvider(anyLong())).thenReturn(Optional.empty());
        when(settings.getAiChatModel(anyLong())).thenReturn(Optional.empty());

        ProfileChatMemoryProvider memory = new ProfileChatMemoryProvider(
                new ChatMessageMemoryStore(messages, new AiProperties()));
        ProfileChatEngine engine = new Lc4jProfileChatEngine(rag, router, settings, memory, assembler);
        return new Harness(engine, assembler, calls, queries);
    }
}
