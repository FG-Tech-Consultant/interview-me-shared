package com.interviewme.contract;

import com.interviewme.aichat.model.ChatMessage;
import com.interviewme.aichat.model.ChatMessageRole;
import com.interviewme.aichat.repository.ChatMessageRepository;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 053 REQ-006 — the chat-message store (what every branch's chat memory reads) as an
 * in-memory list behind the {@link ChatMessageRepository} interface: ids and strictly
 * increasing {@code createdAt} are assigned on first save, and the history query returns
 * newest first like the SQL. Shared by {@code ChatService} and the engine under test, so
 * "what was stored" and "what the next turn sends" are observed end to end.
 *
 * <p>Byte-identical on every branch.
 */
public final class InMemoryChatMessages {

    private final List<ChatMessage> rows = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(1000);
    private final AtomicLong clock = new AtomicLong(1_700_000_000L);
    private final ChatMessageRepository repository;

    public InMemoryChatMessages() {
        ChatMessageRepository repo = mock(ChatMessageRepository.class);
        when(repo.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            synchronized (rows) {
                if (m.getId() == null) {
                    m.setId(ids.incrementAndGet());
                    m.setCreatedAt(Instant.ofEpochSecond(clock.incrementAndGet()));
                    rows.add(m);
                }
            }
            return m;
        });
        when(repo.findBySessionIdOrderByCreatedAtDesc(anyLong(), any(Pageable.class))).thenAnswer(inv -> {
            long sessionId = inv.getArgument(0);
            Pageable page = inv.getArgument(1);
            return newestFirst(sessionId).stream().limit(page.getPageSize()).toList();
        });
        when(repo.findTop10BySessionIdOrderByCreatedAtDesc(anyLong())).thenAnswer(inv ->
                newestFirst(inv.getArgument(0)).stream().limit(10).toList());
        when(repo.findBySessionIdOrderByCreatedAtAsc(anyLong())).thenAnswer(inv -> {
            List<ChatMessage> list = new ArrayList<>(newestFirst(inv.getArgument(0)));
            java.util.Collections.reverse(list);
            return list;
        });
        when(repo.countBySessionIdAndRole(anyLong(), any(ChatMessageRole.class))).thenAnswer(inv -> {
            long sessionId = inv.getArgument(0);
            ChatMessageRole role = inv.getArgument(1);
            return snapshot().stream().filter(m -> m.getSessionId() != null && m.getSessionId() == sessionId && m.getRole() == role).count();
        });
        when(repo.countBySessionIdAndRoleAndCreatedAtAfter(anyLong(), any(ChatMessageRole.class), any(Instant.class)))
                .thenReturn(0L);
        this.repository = repo;
    }

    public ChatMessageRepository repository() {
        return repository;
    }

    /** Every stored message, oldest first. */
    public List<ChatMessage> all() {
        return snapshot();
    }

    /** Stores a message directly (a turn from before the test). */
    public ChatMessage seed(long tenantId, long sessionId, ChatMessageRole role, String content,
                            com.interviewme.aichat.model.ChatMessageStatus status) {
        ChatMessage m = new ChatMessage();
        m.setTenantId(tenantId);
        m.setSessionId(sessionId);
        m.setRole(role);
        m.setContent(content);
        m.setStatus(status);
        return repository.save(m);
    }

    private List<ChatMessage> snapshot() {
        synchronized (rows) {
            return new ArrayList<>(rows);
        }
    }

    private List<ChatMessage> newestFirst(long sessionId) {
        return snapshot().stream()
                .filter(m -> m.getSessionId() != null && m.getSessionId() == sessionId)
                .sorted(Comparator.comparing(ChatMessage::getCreatedAt).thenComparing(ChatMessage::getId).reversed())
                .toList();
    }
}
