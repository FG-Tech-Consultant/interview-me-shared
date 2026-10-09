package com.interviewme.contract.support;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.service.RagService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.aichat.springai.model.ProviderChatModel;
import com.interviewme.aichat.springai.model.ProviderInfo;
import com.interviewme.aichat.springai.model.ProviderKind;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import com.interviewme.service.TenantSettingsService;
import com.interviewme.service.chat.ProfileChatEngine;
import com.interviewme.service.chat.ProfileChatPromptAssembler;
import com.interviewme.springai.chat.SpringAiProfileChatEngine;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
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
 * <p>impl/spring-ai (S-045): the real {@link SpringAiProfileChatEngine} over a
 * {@link RagService} mock and the REAL {@link LlmRouterService} facade (routed
 * {@code ChatClient}: {@code RoutingChatModel} + {@code UsageTrackingAdvisor} +
 * {@code FakeLlmAdvisor}) whose only provider is a scripted Spring AI {@link ChatModel}
 * (reported verbatim: 120 / 30 / 150 tokens). Each call is recorded by a
 * {@link CallAdvisor} placed between usage tracking and the model, so it sees the prompt
 * exactly as the model receives it (after memory, guardrails, retrieval and the reminder)
 * plus the attribution params; a scripted {@link #LLM_DOWN} makes the model throw.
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

        ChatModel scripted = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                String answer;
                synchronized (script) {
                    answer = script.isEmpty() ? "" : script.pollFirst();
                }
                if (LLM_DOWN.equals(answer)) {
                    throw new IllegalStateException("scripted provider outage");
                }
                return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))),
                        ChatResponseMetadata.builder().usage(new DefaultUsage(120, 30, 150)).build());
            }
        };
        AiProperties props = new AiProperties();
        props.setDefaultProvider(PROVIDER);
        ChatModelRegistry registry = new ChatModelRegistry(List.of(new ProviderChatModel(
                new ProviderInfo(PROVIDER, "http://contract.invalid", MODEL, ProviderKind.OLLAMA), scripted)), props);
        CallAdvisor recorder = new CallAdvisor() {
            @Override
            public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
                Map<String, Object> ctx = request.context();
                calls.add(new LlmCall(LlmAdvisorContext.tenantId(ctx), LlmAdvisorContext.userId(ctx),
                        LlmAdvisorContext.requestKind(ctx), systemText(request.prompt()),
                        historyOf(request.prompt())));
                return chain.nextCall(request);
            }

            @Override
            public String getName() {
                return "ContractRecorder";
            }

            @Override
            public int getOrder() {
                return 5;
            }
        };
        LlmRouterService router = new LlmRouterService(registry, props, mock(LlmUsageTrackingService.class),
                event -> { }, 4, 10_000L) {
            @Override
            public ChatClient chatClient(String provider, String model) {
                return super.chatClient(provider, model).mutate().defaultAdvisors(recorder).build();
            }
        };

        TenantSettingsService settings = mock(TenantSettingsService.class);
        when(settings.getAiProvider(anyLong())).thenReturn(Optional.empty());
        when(settings.getAiChatModel(anyLong())).thenReturn(Optional.empty());

        ProfileChatEngine engine = new SpringAiProfileChatEngine(rag, router, settings, messages, new AiProperties(),
                assembler);
        return new Harness(engine, assembler, calls, queries);
    }

    private static String systemText(Prompt prompt) {
        for (Message m : prompt.getInstructions()) {
            if (m instanceof SystemMessage system) return system.getText();
        }
        return null;
    }

    private static List<LlmChatMessage> historyOf(Prompt prompt) {
        List<LlmChatMessage> out = new ArrayList<>();
        for (Message m : prompt.getInstructions()) {
            if (!(m instanceof SystemMessage)) out.add(new LlmChatMessage(m.getMessageType().getValue(), m.getText()));
        }
        return List.copyOf(out);
    }
}
