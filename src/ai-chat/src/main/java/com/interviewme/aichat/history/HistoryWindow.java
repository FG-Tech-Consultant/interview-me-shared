package com.interviewme.aichat.history;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.model.ChatMessageStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 C-004 — the profile-chat history rule as one pure function, so every branch
 * (the manual engine on {@code main}, the framework memory stores on the impl branches)
 * selects exactly the same turns.
 *
 * <p>Rules, unchanged from {@code ChatService.buildConversationHistory}:
 * <ul>
 *   <li>{@code freshContext} (test mode, Spec 043) sends ONLY the current question;</li>
 *   <li>otherwise the window is the newest {@code n} stored messages (FAILED ones count
 *       towards the window, as before, because the repository query is limited first);</li>
 *   <li>FAILED turns (degraded replies) are skipped so they never pollute the context;</li>
 *   <li>the result is in chronological order, roles mapped to {@code user}/{@code assistant}.</li>
 * </ul>
 */
public final class HistoryWindow {

    private HistoryWindow() {
        throw new AssertionError("no instances");
    }

    /**
     * @param recent       stored messages of the session, NEWEST FIRST (repository order)
     * @param n            window size ({@code ai.chat.max-context-messages}); values below 1 count as 1
     * @param freshContext when true, only {@code question} is returned
     * @param question     the current visitor question
     */
    public static List<LlmChatMessage> select(List<ChatMessage> recent, int n, boolean freshContext,
                                              String question) {
        if (freshContext) {
            return List.of(new LlmChatMessage("user", question));
        }
        if (recent == null || recent.isEmpty()) {
            return new ArrayList<>();
        }
        int limit = Math.min(Math.max(1, n), recent.size());
        List<LlmChatMessage> history = new ArrayList<>(limit);
        for (int i = limit - 1; i >= 0; i--) {
            ChatMessage msg = recent.get(i);
            if (msg.getStatus() == ChatMessageStatus.FAILED) continue;
            String role = msg.getRole() == ChatMessageRole.USER ? "user" : "assistant";
            history.add(new LlmChatMessage(role, msg.getContent()));
        }
        return history;
    }
}
