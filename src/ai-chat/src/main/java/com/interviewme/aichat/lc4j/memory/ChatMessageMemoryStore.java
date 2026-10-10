package com.interviewme.aichat.lc4j.memory;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.history.HistoryWindow;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.repository.ChatMessageRepository;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 L-042 (C15) — the profile chat's history as a LangChain4j {@link ChatMemoryStore},
 * <b>read-only</b>.
 *
 * <p>LangChain4j assumes the memory owns persistence ({@code updateMessages} after every turn).
 * Here {@code ChatService} owns it: it stores the visitor's original message (never the PII
 * rewrite, never the sandwich reminder), the final answer, and FAILED degraded turns, exactly as
 * on main. So this store only reads: {@link #getMessages} loads the newest
 * {@code ai.chat.max-context-messages} rows of the session from {@link ChatMessageRepository} and
 * applies the shared {@link HistoryWindow} rule (FAILED turns skipped, chronological order);
 * {@link #updateMessages} and {@link #deleteMessages} are deliberate no-ops.
 *
 * <p>The memory id is the chat session id.
 */
@Component
@Slf4j
public class ChatMessageMemoryStore implements ChatMemoryStore {

    private final ChatMessageRepository repository;
    private final AiProperties aiProperties;

    public ChatMessageMemoryStore(ChatMessageRepository repository, AiProperties aiProperties) {
        this.repository = repository;
        this.aiProperties = aiProperties;
    }

    /** Window size ({@code ai.chat.max-context-messages}, at least 1). */
    public int windowSize() {
        return Math.max(1, aiProperties.getChat().getMaxContextMessages());
    }

    /**
     * The session's history window as main's {@code ManualProfileChatEngine.loadHistory} reads it
     * (one repository query, {@link HistoryWindow} rule), in the neutral message type.
     */
    public List<LlmChatMessage> window(Object memoryId) {
        Long sessionId = sessionId(memoryId);
        int limit = windowSize();
        List<ChatMessage> recent = repository.findBySessionIdOrderByCreatedAtDesc(sessionId, PageRequest.of(0, limit));
        return HistoryWindow.select(recent, limit, false, null);
    }

    @Override
    public List<dev.langchain4j.data.message.ChatMessage> getMessages(Object memoryId) {
        if (sessionId(memoryId) == null) {
            return new ArrayList<>();
        }
        List<LlmChatMessage> window = window(memoryId);
        List<dev.langchain4j.data.message.ChatMessage> out = new ArrayList<>(window.size());
        for (LlmChatMessage m : window) {
            out.add(LlmMessageMapper.toChatMessage(m));
        }
        return out;
    }

    /** No-op: {@code ChatService} persists the turn (original question, final answer) itself. */
    @Override
    public void updateMessages(Object memoryId, List<dev.langchain4j.data.message.ChatMessage> messages) {
        log.trace("read-only chat memory: update ignored memoryId={} size={}", memoryId,
                messages == null ? 0 : messages.size());
    }

    /** No-op: sessions are deleted through their own lifecycle, never by the framework. */
    @Override
    public void deleteMessages(Object memoryId) {
        log.trace("read-only chat memory: delete ignored memoryId={}", memoryId);
    }

    private static Long sessionId(Object memoryId) {
        if (memoryId instanceof Long l) return l;
        if (memoryId instanceof Number n) return n.longValue();
        if (memoryId instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
