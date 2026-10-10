package com.interviewme.aichat.lc4j.memory;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import dev.langchain4j.data.message.ChatMessage;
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
 * assistant: a {@link MessageWindowChatMemory} (id = session id) over a turn-scoped store.
 *
 * <p>{@code ChatService} owns persistence (the visitor's original message, the final answer,
 * FAILED degraded turns), so the framework never writes the database. The engine reads the
 * session window once with main's rule ({@link ChatMessageMemoryStore#window}, i.e.
 * {@code HistoryWindow}), applies the sandwich reminder to the last user message exactly as main
 * does, and seeds the memory with every message <em>before</em> that last user message;
 * AiServices then appends the last user message itself. The request therefore carries exactly
 * main's message list. The turn store holds AiServices' writes (the outgoing user message, the
 * answer) in memory for the call only and is discarded afterwards.
 *
 * <p>The memory's cap never evicts: the window is enforced by {@code HistoryWindow} before
 * seeding.
 */
@Component
public class ProfileChatMemoryProvider {

    private final ChatMessageMemoryStore store;

    public ProfileChatMemoryProvider(ChatMessageMemoryStore store) {
        this.store = store;
    }

    /** The session's stored window, main's rule (see {@link ChatMessageMemoryStore#window}). */
    public List<LlmChatMessage> window(Object sessionId) {
        return store.window(sessionId);
    }

    /** A fresh provider for one turn whose memory starts with {@code earlierTurns} (never share it across turns). */
    public ChatMemoryProvider forTurn(List<LlmChatMessage> earlierTurns) {
        List<ChatMessage> seed = new ArrayList<>(earlierTurns.size());
        for (LlmChatMessage m : earlierTurns) {
            seed.add(LlmMessageMapper.toChatMessage(m));
        }
        TurnStore turnStore = new TurnStore(seed);
        int cap = earlierTurns.size() + 2;  // + system message + the outgoing user message
        return memoryId -> MessageWindowChatMemory.builder()
                .id(memoryId)
                .maxMessages(cap)
                .alwaysKeepSystemMessageFirst(true)
                .chatMemoryStore(turnStore)
                .build();
    }

    /** Turn-scoped store: starts with the seed, keeps later writes in this object only. */
    static final class TurnStore implements ChatMemoryStore {
        private final List<ChatMessage> seed;
        private final Map<Object, List<ChatMessage>> messages = new HashMap<>();

        TurnStore(List<ChatMessage> seed) {
            this.seed = seed;
        }

        @Override
        public synchronized List<ChatMessage> getMessages(Object memoryId) {
            return new ArrayList<>(messages.computeIfAbsent(memoryId, id -> new ArrayList<>(seed)));
        }

        @Override
        public synchronized void updateMessages(Object memoryId, List<ChatMessage> updated) {
            messages.put(memoryId, new ArrayList<>(updated));
        }

        @Override
        public synchronized void deleteMessages(Object memoryId) {
            messages.put(memoryId, new ArrayList<>());
        }
    }

    /** For tests: the memory one turn would use. */
    ChatMemory memoryFor(Object memoryId, List<LlmChatMessage> earlierTurns) {
        return forTurn(earlierTurns).get(memoryId);
    }
}
