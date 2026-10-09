package com.interviewme.contract;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.history.HistoryWindow;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 REQ-006 — the profile-chat history window every branch's memory must select:
 * the newest N stored messages (FAILED ones count towards N but are never sent),
 * chronological order, roles mapped to {@code user}/{@code assistant}, and only the
 * question when the turn asks for a fresh context.
 */
class HistoryWindowContractTest {

    @Test
    void returnsTheWindowInChronologicalOrder() {
        // Stored newest first, as the repository returns them.
        List<ChatMessage> recent = newestFirst(
                msg(ChatMessageRole.USER, "q1"), msg(ChatMessageRole.ASSISTANT, "a1"),
                msg(ChatMessageRole.USER, "q2"));

        List<LlmChatMessage> window = HistoryWindow.select(recent, 10, false, "q2");

        assertThat(window).containsExactly(
                new LlmChatMessage("user", "q1"),
                new LlmChatMessage("assistant", "a1"),
                new LlmChatMessage("user", "q2"));
    }

    @Test
    void keepsOnlyTheNewestN() {
        List<ChatMessage> recent = newestFirst(
                msg(ChatMessageRole.USER, "q1"), msg(ChatMessageRole.ASSISTANT, "a1"),
                msg(ChatMessageRole.USER, "q2"), msg(ChatMessageRole.ASSISTANT, "a2"),
                msg(ChatMessageRole.USER, "q3"));

        List<LlmChatMessage> window = HistoryWindow.select(recent, 3, false, "q3");

        assertThat(window).extracting(LlmChatMessage::content).containsExactly("q2", "a2", "q3");
    }

    @Test
    void failedTurnsAreSkippedButCountTowardsTheWindow() {
        List<ChatMessage> recent = newestFirst(
                msg(ChatMessageRole.USER, "q1"), failed("degraded reply"),
                msg(ChatMessageRole.USER, "q2"));

        assertThat(HistoryWindow.select(recent, 10, false, "q2"))
                .extracting(LlmChatMessage::content).containsExactly("q1", "q2");
        assertThat(HistoryWindow.select(recent, 2, false, "q2"))
                .extracting(LlmChatMessage::content).containsExactly("q2");
    }

    @Test
    void freshContextSendsOnlyTheQuestion() {
        List<ChatMessage> recent = newestFirst(
                msg(ChatMessageRole.USER, "q1"), msg(ChatMessageRole.ASSISTANT, "a1"),
                msg(ChatMessageRole.USER, "q2"));

        assertThat(HistoryWindow.select(recent, 10, true, "q2"))
                .containsExactly(new LlmChatMessage("user", "q2"));
    }

    @Test
    void emptyStoreYieldsAnEmptyWindow() {
        assertThat(HistoryWindow.select(List.of(), 10, false, "q")).isEmpty();
        assertThat(HistoryWindow.select(null, 10, false, "q")).isEmpty();
    }

    @Test
    void windowBelowOneCountsAsOne() {
        List<ChatMessage> recent = newestFirst(msg(ChatMessageRole.ASSISTANT, "a1"), msg(ChatMessageRole.USER, "q2"));

        assertThat(HistoryWindow.select(recent, 0, false, "q2"))
                .extracting(LlmChatMessage::content).containsExactly("q2");
    }

    private static List<ChatMessage> newestFirst(ChatMessage... chronological) {
        List<ChatMessage> list = new ArrayList<>(List.of(chronological));
        java.util.Collections.reverse(list);
        return list;
    }

    private static ChatMessage msg(ChatMessageRole role, String content) {
        ChatMessage m = new ChatMessage();
        m.setRole(role);
        m.setContent(content);
        m.setStatus(ChatMessageStatus.DELIVERED);
        return m;
    }

    private static ChatMessage failed(String content) {
        ChatMessage m = msg(ChatMessageRole.ASSISTANT, content);
        m.setStatus(ChatMessageStatus.FAILED);
        return m;
    }
}
