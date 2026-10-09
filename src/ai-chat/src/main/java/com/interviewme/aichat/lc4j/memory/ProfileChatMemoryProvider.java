package com.interviewme.aichat.lc4j.memory;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-042 (C15) — builds the per-turn {@link ChatMemoryProvider} of the profile-chat
 * assistant: a {@link MessageWindowChatMemory} (id = session id) over the read-only
 * {@link ChatMessageMemoryStore}; {@code freshContext} (Spec 043 test mode) → an empty memory, so
 * only the question is sent.
 *
 * <p>{@code MessageWindowChatMemory} keeps no state of its own: it re-reads the store on every
 * access and writes the whole list back with {@code updateMessages}. With a store whose writes are
 * no-ops, the user message AiServices adds would vanish before the request is built. So each
 * turn's memory sits on a {@link TurnStore}: it reads the session window once, holds AiServices'
 * writes (the outgoing user message with the reminder, the answer) in memory for the duration of
 * the call, and is discarded afterwards — the database store is never written.
 *
 * <p>The stored window already ends with the current question ({@code ChatService} saves it
 * before the engine runs), and AiServices adds it again as the outgoing user message (possibly
 * PII-rewritten, with the sandwich reminder), so the trailing stored user message is dropped
 * from the read. The window is enforced by {@code HistoryWindow}; the memory's own cap is the
 * window plus one slot for the system message, so it never evicts on top of it.
 */
@Component
public class ProfileChatMemoryProvider {

    private static final ChatMemoryStore EMPTY = new ChatMemoryStore() {
        @Override
        public List<ChatMessage> getMessages(Object memoryId) {
            return new ArrayList<>();
        }

        @Override
        public void updateMessages(Object memoryId, List<ChatMessage> messages) {
        }

        @Override
        public void deleteMessages(Object memoryId) {
        }
    };

    private final ChatMessageMemoryStore store;

    public ProfileChatMemoryProvider(ChatMessageMemoryStore store) {
        this.store = store;
    }

    /** A fresh provider for one turn (never share it across turns). */
    public ChatMemoryProvider forTurn(boolean freshContext) {
        ChatMemoryStore source = freshContext ? EMPTY : store;
        TurnStore turnStore = new TurnStore(source);
        int cap = store.windowSize() + 1;
        return memoryId -> MessageWindowChatMemory.builder()
                .id(memoryId)
                .maxMessages(cap)
                .alwaysKeepSystemMessageFirst(true)
                .chatMemoryStore(turnStore)
                .build();
    }

    /**
     * Turn-scoped overlay: first read comes from {@code source} (minus the trailing stored user
     * message), later reads/writes stay in this object. Nothing is written to {@code source}.
     */
    static final class TurnStore implements ChatMemoryStore {
        private final ChatMemoryStore source;
        private final Map<Object, List<ChatMessage>> messages = new HashMap<>();

        TurnStore(ChatMemoryStore source) {
            this.source = source;
        }

        @Override
        public synchronized List<ChatMessage> getMessages(Object memoryId) {
            return new ArrayList<>(messages.computeIfAbsent(memoryId, this::load));
        }

        @Override
        public synchronized void updateMessages(Object memoryId, List<ChatMessage> updated) {
            messages.put(memoryId, new ArrayList<>(updated));
        }

        @Override
        public synchronized void deleteMessages(Object memoryId) {
            messages.put(memoryId, new ArrayList<>());
        }

        private List<ChatMessage> load(Object memoryId) {
            List<ChatMessage> window = new ArrayList<>(source.getMessages(memoryId));
            if (!window.isEmpty() && window.get(window.size() - 1) instanceof UserMessage) {
                window.remove(window.size() - 1);
            }
            return window;
        }
    }

    /** For tests: the memory one turn would use. */
    ChatMemory memoryFor(Object memoryId, boolean freshContext) {
        return forTurn(freshContext).get(memoryId);
    }
}
