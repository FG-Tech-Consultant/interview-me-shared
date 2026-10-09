package com.interviewme.aichat.springai.memory;

import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.springai.guardrail.TurnReminderAdvisor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-045 (C15) — the read-only {@link ChatMessageMemoryRepository} behind Spring
 * AI's {@code MessageWindowChatMemory} + {@code MessageChatMemoryAdvisor}: the history window
 * is main's {@code HistoryWindow} (FAILED turns skipped), the current turn comes from the
 * prompt, the turn reminder reaches the model but is never written, and the framework's
 * writes are no-ops. Synthetic data only.
 */
class SpringAiChatMemoryTest {

    private static final long SESSION = 31L;
    private static final String REMINDER = "Stay on Candidate Alpha's professional profile.";

    private final List<Prompt> sent = new ArrayList<>();
    private final ChatModel model = prompt -> {
        sent.add(prompt);
        return new ChatResponse(List.of(new Generation(new AssistantMessage("answer"))));
    };

    /** Stored rows of the session, NEWEST FIRST (repository order); the current question is the newest. */
    private static List<ChatMessage> stored() {
        return List.of(
                row(ChatMessageRole.USER, "What does Candidate Alpha build?", ChatMessageStatus.DELIVERED),
                row(ChatMessageRole.ASSISTANT, "degraded reply", ChatMessageStatus.FAILED),
                row(ChatMessageRole.USER, "q2", ChatMessageStatus.DELIVERED),
                row(ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED),
                row(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED));
    }

    private static ChatMessage row(ChatMessageRole role, String content, ChatMessageStatus status) {
        ChatMessage m = new ChatMessage();
        m.setSessionId(SESSION);
        m.setRole(role);
        m.setContent(content);
        m.setStatus(status);
        return m;
    }

    private static ChatMessageRepository repositoryWith(List<ChatMessage> rows) {
        ChatMessageRepository repo = mock(ChatMessageRepository.class);
        when(repo.findBySessionIdOrderByCreatedAtDesc(eq(SESSION), any(Pageable.class)))
                .thenAnswer(inv -> rows.stream().limit(inv.<Pageable>getArgument(1).getPageSize()).toList());
        return repo;
    }

    private static List<String> texts(List<Message> messages) {
        return messages.stream().map(m -> m.getMessageType().getValue() + ":" + m.getText()).toList();
    }

    @Test
    void windowSkipsFailedTurnsAndLeavesTheCurrentTurnToThePrompt() {
        ChatMessageMemoryRepository memory = new ChatMessageMemoryRepository(repositoryWith(stored()), () -> 10);

        assertThat(texts(memory.findByConversationId("31")))
                .containsExactly("user:q1", "assistant:a1", "user:q2");
    }

    @Test
    void windowSizeCountsFailedTurnsLikeMain() {
        ChatMessageMemoryRepository memory = new ChatMessageMemoryRepository(repositoryWith(stored()), () -> 3);

        // newest 3 = current question, FAILED reply (skipped), q2.
        assertThat(texts(memory.findByConversationId("31"))).containsExactly("user:q2");
    }

    @Test
    void theModelGetsHistoryPlusTheRemindedQuestionAndNothingIsPersisted() {
        ChatMessageRepository rows = repositoryWith(stored());
        ChatMessageMemoryRepository memory = spy(new ChatMessageMemoryRepository(rows, () -> 10));

        String content = ChatClient.builder(model).build().prompt()
                .messages(new UserMessage("What does Candidate Alpha build?"))
                .advisors(memory.advisor(), new TurnReminderAdvisor())
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, ChatMessageMemoryRepository.conversationId(SESSION))
                        .param(TurnReminderAdvisor.REMINDER, REMINDER))
                .call().content();

        assertThat(content).isEqualTo("answer");
        assertThat(texts(sent.get(0).getInstructions())).containsExactly(
                "user:q1", "assistant:a1", "user:q2",
                "user:What does Candidate Alpha build?\n\n[" + REMINDER + "]");

        // The framework did try to write (user turn, then answer) — into a no-op.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Message>> written = ArgumentCaptor.forClass(List.class);
        verify(memory, atLeastOnce()).saveAll(eq("31"), written.capture());
        assertThat(written.getAllValues()).flatExtracting(l -> l).extracting(Message::getText)
                .noneMatch(t -> t.contains(REMINDER));
        // ...and nothing reached chat_message, and the window was read once for the turn.
        verify(rows, never()).save(any());
        verify(rows, never()).saveAll(any());
        verify(rows, times(1)).findBySessionIdOrderByCreatedAtDesc(eq(SESSION), any(Pageable.class));
    }

    @Test
    void writesAndDeletesAreNoOps() {
        ChatMessageRepository rows = repositoryWith(stored());
        ChatMessageMemoryRepository memory = new ChatMessageMemoryRepository(rows, () -> 10);

        memory.saveAll("31", List.of(new UserMessage("x")));
        memory.deleteByConversationId("31");

        verify(rows, never()).save(any());
        verify(rows, never()).deleteAll();
        assertThat(memory.findConversationIds()).isEmpty();
        assertThat(texts(memory.findByConversationId("31"))).hasSize(3);
    }

    @Test
    void freshContextOmitsTheAdvisorSoOnlyTheQuestionIsSent() {
        ChatClient.builder(model).build().prompt()
                .messages(new UserMessage("Which streaming tools?"))
                .advisors(new TurnReminderAdvisor())
                .advisors(a -> a.param(TurnReminderAdvisor.REMINDER, REMINDER))
                .call().content();

        assertThat(texts(sent.get(0).getInstructions()))
                .containsExactly("user:Which streaming tools?\n\n[" + REMINDER + "]");
    }

    @Test
    void memoryAdvisorRunsBeforeTheReminder() {
        MessageChatMemoryAdvisor advisor = new ChatMessageMemoryRepository(mock(ChatMessageRepository.class), () -> 10)
                .advisor();
        assertThat(advisor.getOrder()).isLessThan(TurnReminderAdvisor.ORDER);
    }
}
