package com.interviewme.aichat.history;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HistoryWindowTest {

    private static ChatMessage msg(ChatMessageRole role, String content, ChatMessageStatus status) {
        ChatMessage m = new ChatMessage();
        m.setRole(role);
        m.setContent(content);
        m.setStatus(status);
        return m;
    }

    /** Newest first, as the repository returns them. */
    private static final List<ChatMessage> RECENT = List.of(
            msg(ChatMessageRole.USER, "q3", ChatMessageStatus.DELIVERED),
            msg(ChatMessageRole.ASSISTANT, "degraded", ChatMessageStatus.FAILED),
            msg(ChatMessageRole.USER, "q2", ChatMessageStatus.DELIVERED),
            msg(ChatMessageRole.ASSISTANT, "a1", ChatMessageStatus.DELIVERED),
            msg(ChatMessageRole.USER, "q1", ChatMessageStatus.DELIVERED));

    @Test
    void returnsChronologicalOrderAndSkipsFailedTurns() {
        assertThat(HistoryWindow.select(RECENT, 10, false, "q3")).containsExactly(
                new LlmChatMessage("user", "q1"),
                new LlmChatMessage("assistant", "a1"),
                new LlmChatMessage("user", "q2"),
                new LlmChatMessage("user", "q3"));
    }

    @Test
    void windowCountsFailedTurnsBeforeSkippingThem() {
        // Window of 3 = q3, degraded, q2 → degraded dropped.
        assertThat(HistoryWindow.select(RECENT, 3, false, "q3")).containsExactly(
                new LlmChatMessage("user", "q2"),
                new LlmChatMessage("user", "q3"));
    }

    @Test
    void freshContextSendsOnlyTheQuestion() {
        assertThat(HistoryWindow.select(RECENT, 10, true, "only this"))
                .containsExactly(new LlmChatMessage("user", "only this"));
    }

    @Test
    void windowBelowOneCountsAsOne() {
        assertThat(HistoryWindow.select(RECENT, 0, false, "q3"))
                .containsExactly(new LlmChatMessage("user", "q3"));
    }

    @Test
    void emptyHistoryIsEmpty() {
        assertThat(HistoryWindow.select(List.of(), 10, false, "q")).isEmpty();
    }
}
