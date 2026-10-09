package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Spec 053 L-028 — shared synthetic fakes for the LangChain4j RAG tests (no network, no Docker). */
public final class Lc4jRagFakes {

    private Lc4jRagFakes() {
    }

    /** A chat model answering with {@code reply(request)} (throw to simulate an outage); records requests. */
    public static final class RecordingChatModel implements ChatModel {
        private final Function<ChatRequest, String> reply;
        public final List<ChatRequest> requests = new CopyOnWriteArrayList<>();

        public RecordingChatModel(Function<ChatRequest, String> reply) {
            this.reply = reply;
        }

        public static RecordingChatModel answering(String text) {
            return new RecordingChatModel(r -> text);
        }

        public static RecordingChatModel failing() {
            return new RecordingChatModel(r -> {
                throw new IllegalStateException("model down (synthetic)");
            });
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            requests.add(request);
            return ChatResponse.builder().aiMessage(AiMessage.from(reply.apply(request))).build();
        }

        public static String system(ChatRequest r) {
            return r.messages().stream().filter(m -> m instanceof SystemMessage)
                    .map(m -> ((SystemMessage) m).text()).findFirst().orElse(null);
        }

        public static String user(ChatRequest r) {
            ChatMessage last = r.messages().get(r.messages().size() - 1);
            return last instanceof UserMessage u ? u.singleText() : null;
        }
    }

    /** A router facade mock whose {@code chatModel(..)} is {@code model} for every provider. */
    public static LlmRouterService router(ChatModel model) {
        LlmRouterService router = mock(LlmRouterService.class);
        when(router.chatModel(nullable(String.class), nullable(String.class))).thenReturn(model);
        when(router.defaultProviderLabel()).thenReturn("synthetic/answer-model");
        when(router.providerLabel(nullable(String.class))).thenReturn("synthetic/rerank-model");
        when(router.hasProvider(nullable(String.class))).thenReturn(false);
        return router;
    }

    public static ContentEmbedding ce(long id, long tenantId, ContentType type, long contentId, String text) {
        ContentEmbedding ce = new ContentEmbedding();
        ce.setId(id);
        ce.setTenantId(tenantId);
        ce.setContentType(type);
        ce.setContentId(contentId);
        ce.setContentText(text);
        return ce;
    }

    public static DocumentChunk chunk(long id, long tenantId, ContentType type, long contentId, Long parentId,
                                      String text) {
        DocumentChunk c = new DocumentChunk();
        c.setId(id);
        c.setTenantId(tenantId);
        c.setContentType(type);
        c.setContentId(contentId);
        c.setParentChunkId(parentId);
        c.setChunkText(text);
        return c;
    }
}
