package com.interviewme.aichat.springai.memory;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.history.HistoryWindow;
import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.repository.ChatMessageRepository;
import com.interviewme.aichat.springai.model.LlmMessageMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

/**
 * Spec 053 S-042 (C15) — a READ-ONLY {@link ChatMemoryRepository} over the existing
 * {@code chat_message} table.
 *
 * <p>Spring AI's memory assumes it owns persistence: {@code MessageChatMemoryAdvisor} adds
 * the user turn before the call and the answer after it. Here {@code ChatService} persists
 * every message itself (with status, tokens, provider, the degraded path, audit), exactly as
 * on main, so the honest adaptation is a repository whose writes are no-ops:
 * <ul>
 *   <li>{@link #findByConversationId} — the conversation id is the chat session id; the
 *       newest {@code n} stored messages go through {@link HistoryWindow#select} (FAILED turns
 *       skipped, chronological), the same rule as main;</li>
 *   <li>{@link #saveAll} / {@link #deleteByConversationId} — no-ops, so neither the turn
 *       reminder nor any other outgoing-prompt change can ever be stored by the framework.</li>
 * </ul>
 *
 * <p><b>The current turn.</b> {@code ChatService} stores the visitor's question BEFORE the
 * engine runs, so the window's newest message is the current turn. Spring AI's chat flow
 * carries that turn as the prompt's user message ({@code .user(question)}) and the memory
 * advisor PREPENDS the memory to it, so the window minus that trailing user message is what
 * this repository returns. The message list sent is then exactly main's
 * {@code HistoryWindow.select(recent, n, false, question)}. (Main differs only if the current
 * question was not stored first, which {@code ChatService} never does.)
 *
 * <p><b>Turn-scoped.</b> {@code MessageWindowChatMemory.add(..)} re-reads the repository
 * before every {@code saveAll}, and the memory advisor calls it twice per turn (user turn
 * before, answer after). To keep main's single history query per turn, an instance memoises
 * its first read per conversation: create one per call (the engine does), never share one.
 */
@Slf4j
public class ChatMessageMemoryRepository implements ChatMemoryRepository {

    private final ChatMessageRepository messages;
    private final IntSupplier windowSize;
    private final Map<String, List<Message>> readOnce = new HashMap<>();

    /**
     * @param messages   the {@code chat_message} repository
     * @param windowSize {@code ai.chat.max-context-messages}, read per call (values below 1 count as 1)
     */
    public ChatMessageMemoryRepository(ChatMessageRepository messages, IntSupplier windowSize) {
        this.messages = messages;
        this.windowSize = windowSize;
    }

    /** Conversation id of a chat session. */
    public static String conversationId(Long sessionId) {
        return String.valueOf(sessionId);
    }

    @Override
    public List<String> findConversationIds() {
        // Not enumerable through the framework: sessions are owned by ChatService.
        return List.of();
    }

    @Override
    public List<Message> findByConversationId(String conversationId) {
        return List.copyOf(readOnce.computeIfAbsent(conversationId, this::load));
    }

    private List<Message> load(String conversationId) {
        int n = Math.max(1, windowSize.getAsInt());
        Long sessionId = conversationId == null || "null".equals(conversationId) ? null : Long.valueOf(conversationId);
        List<ChatMessage> recent = messages.findBySessionIdOrderByCreatedAtDesc(sessionId, PageRequest.of(0, n));
        List<LlmChatMessage> window = HistoryWindow.select(recent, n, false, null);
        if (!window.isEmpty() && "user".equals(window.get(window.size() - 1).role())) {
            window = window.subList(0, window.size() - 1);
        }
        List<Message> out = new ArrayList<>(window.size());
        for (LlmChatMessage m : window) {
            out.add(LlmMessageMapper.toMessage(m));
        }
        return out;
    }

    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        log.debug("ChatMessageMemoryRepository is read-only: saveAll ignored conversationId={} messages={}",
                conversationId, messages == null ? 0 : messages.size());
    }

    @Override
    public void deleteByConversationId(String conversationId) {
        log.debug("ChatMessageMemoryRepository is read-only: delete ignored conversationId={}", conversationId);
    }

    /** {@code MessageWindowChatMemory} over this repository, window = the current {@code ai.chat.max-context-messages}. */
    public ChatMemory chatMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(this)
                .maxMessages(Math.max(1, windowSize.getAsInt()))
                .build();
    }

    /**
     * The memory advisor for one call (default order: outermost). Pass the conversation id
     * with {@code .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId(sessionId)))}.
     * A {@code freshContext} turn (test mode) simply does not attach it.
     */
    public MessageChatMemoryAdvisor advisor() {
        return MessageChatMemoryAdvisor.builder(chatMemory()).build();
    }
}
