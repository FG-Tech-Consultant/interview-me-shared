package com.interviewme.aichat.lc4j.memory;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;
import com.interviewme.aichat.repository.ChatMessageRepository;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.V;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Spec 053 L-042 / L-045 — the read-only LangChain4j chat memory over the stored session
 * (synthetic messages): the shared history window (FAILED turns skipped), a per-turn memory seeded
 * with the turns before the last user message (AiServices sends that one with the reminder), and
 * nothing ever written back.
 */
class Lc4jChatMemoryTest {

    private static final long SESSION = 31L;

    private ChatMessageRepository repository;
    private List<ChatMessage> newestFirst;
    private ChatMessageMemoryStore store;

    interface Assistant {
        @dev.langchain4j.service.SystemMessage("{{s}}")
        @dev.langchain4j.service.UserMessage("{{q}}")
        String ask(@MemoryId Object session, @V("s") String system, @V("q") String question);
    }

    @BeforeEach
    void setUp() {
        newestFirst = new ArrayList<>();
        repository = mock(ChatMessageRepository.class);
        when(repository.findBySessionIdOrderByCreatedAtDesc(anyLong(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    Pageable page = inv.getArgument(1);
                    return newestFirst.subList(0, Math.min(page.getPageSize(), newestFirst.size()));
                });
        store = spy(new ChatMessageMemoryStore(repository, new AiProperties()));
    }

    /** Appends a stored row (chronologically), keeping the list newest first like the repository. */
    private void stored(ChatMessageRole role, String content, ChatMessageStatus status) {
        ChatMessage m = new ChatMessage();
        m.setSessionId(SESSION);
        m.setTenantId(1L);
        m.setRole(role);
        m.setContent(content);
        m.setStatus(status);
        newestFirst.add(0, m);
    }

    @Test
    void storeAppliesTheHistoryWindowAndSkipsFailedTurns() {
        stored(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.USER, "q2", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.ASSISTANT, "degraded", ChatMessageStatus.FAILED);
        stored(ChatMessageRole.USER, "q3", ChatMessageStatus.DELIVERED);

        assertThat(store.getMessages(SESSION)).containsExactly(
                UserMessage.from("q1"), AiMessage.from("a1"), UserMessage.from("q2"), UserMessage.from("q3"));
    }

    @Test
    void windowSizeComesFromMaxContextMessages() {
        AiProperties props = new AiProperties();
        props.getChat().setMaxContextMessages(2);
        ChatMessageMemoryStore small = new ChatMessageMemoryStore(repository, props);
        stored(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.USER, "q2", ChatMessageStatus.DELIVERED);

        assertThat(small.getMessages(SESSION)).containsExactly(AiMessage.from("a1"), UserMessage.from("q2"));
    }

    @Test
    void writesAreNoOps() {
        stored(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);

        store.updateMessages(SESSION, List.of(UserMessage.from("injected")));
        store.deleteMessages(SESSION);

        assertThat(store.getMessages(SESSION)).containsExactly(UserMessage.from("q1"));
        verify(repository, org.mockito.Mockito.times(1)).findBySessionIdOrderByCreatedAtDesc(eq(SESSION), any(Pageable.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void aTurnSendsTheSeededTurnsPlusTheOutgoingMessageAndPersistsNothing() {
        stored(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED);
        stored(ChatMessageRole.ASSISTANT, "degraded", ChatMessageStatus.FAILED);
        stored(ChatMessageRole.USER, "What does Candidate Alpha build?", ChatMessageStatus.DELIVERED);
        List<ChatRequest> sent = new ArrayList<>();
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                sent.add(request);
                return ChatResponse.builder().aiMessage(AiMessage.from("Pipelines.")).build();
            }
        };
        ProfileChatMemoryProvider provider = new ProfileChatMemoryProvider(store);
        List<LlmChatMessage> window = provider.window(SESSION);
        assertThat(window).containsExactly(new LlmChatMessage("user", "q1"), new LlmChatMessage("assistant", "a1"),
                new LlmChatMessage("user", "What does Candidate Alpha build?"));
        Assistant assistant = AiServices.builder(Assistant.class)
                .chatModel(model).chatMemoryProvider(provider.forTurn(window.subList(0, window.size() - 1))).build();
        String outgoing = "What does Candidate Alpha build?\n\n[Stay on the profile.]";

        assertThat(assistant.ask(SESSION, "SYSTEM", outgoing)).isEqualTo("Pipelines.");

        assertThat(sent.get(0).messages()).containsExactly(SystemMessage.from("SYSTEM"),
                UserMessage.from("q1"), AiMessage.from("a1"), UserMessage.from(outgoing));
        // The reminder (and the answer) never reach the store: its writes were not even attempted,
        // and the repository saw reads only.
        verify(store, org.mockito.Mockito.never()).updateMessages(any(), any());
        verify(store, org.mockito.Mockito.never()).deleteMessages(any());
        verify(repository, org.mockito.Mockito.never()).save(any());
        assertThat(store.getMessages(SESSION)).extracting(m -> m.toString())
                .noneMatch(s -> s.contains("Stay on the profile."));
    }

    @Test
    void anEmptySeedIsAnEmptyMemory() {
        stored(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED);
        ChatMemory memory = new ProfileChatMemoryProvider(store).memoryFor(SESSION, List.of());

        assertThat(memory.messages()).isEmpty();
        verifyNoMoreInteractions(repository);
    }

    @Test
    void eachTurnStartsFromItsSeedAgain() {
        ProfileChatMemoryProvider provider = new ProfileChatMemoryProvider(store);
        List<LlmChatMessage> seed = List.of(new LlmChatMessage("user", "q1"));
        ChatMemory first = provider.memoryFor(SESSION, seed);
        first.add(UserMessage.from("turn-local"));

        assertThat(provider.memoryFor(SESSION, seed).messages()).containsExactly(UserMessage.from("q1"));
        assertThat(first.messages()).containsExactly(UserMessage.from("q1"), UserMessage.from("turn-local"));
    }
}
