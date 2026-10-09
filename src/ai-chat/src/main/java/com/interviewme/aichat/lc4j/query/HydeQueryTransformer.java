package com.interviewme.aichat.lc4j.query;

import com.interviewme.aichat.lc4j.rag.RagQueries;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.query.transformer.QueryTransformer;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * Spec 053 L-023 (C9) — Hypothetical Document Embeddings. LangChain4j has no HyDE transformer, so
 * this one is custom: it asks the model for a short passage (main's {@code HyDEService} prompt,
 * system + user) and emits the ORIGINAL query plus a second {@link Query} whose text is the passage
 * and whose invocation parameters carry {@code hyde=true}. The pipeline routes that query to the
 * content_embedding vector lane only, embedded with the DOCUMENT prefix (it resembles a document).
 *
 * <p>A failed or blank generation yields the original query only (main: "will use standard query
 * embedding").
 */
@Slf4j
public class HydeQueryTransformer implements QueryTransformer {

    static final String SYSTEM_PROMPT = """
        You expand search queries for a document retrieval system using the HyDE technique. \
        Given a question, write one short passage (3-5 sentences) resembling the kind of \
        document section that would contain the answer. This passage is only embedded to \
        retrieve semantically similar real documents — it is never shown to a user, so it \
        need not be accurate. Write in the question's language, describe relevant topics and \
        terminology, and avoid meta-commentary. Output only the passage.""";

    private final ChatModel chatModel;
    private final Consumer<String> onPassage;

    /** @param onPassage receives the generated passage (trace hook); may be {@code null} */
    public HydeQueryTransformer(ChatModel chatModel, Consumer<String> onPassage) {
        this.chatModel = chatModel;
        this.onPassage = onPassage != null ? onPassage : p -> { };
    }

    @Override
    public Collection<Query> transform(Query query) {
        try {
            String passage = chatModel.chat(ChatRequest.builder()
                    .messages(SystemMessage.from(SYSTEM_PROMPT), UserMessage.from(query.text()))
                    .build()).aiMessage().text();
            if (passage == null || passage.isBlank()) {
                return List.of(query);
            }
            onPassage.accept(passage);
            log.info("HyDE generated hypoDocLen={}", passage.length());
            return List.of(query, Query.from(passage, RagQueries.withParam(query.metadata(), RagQueries.HYDE_PARAM, true)));
        } catch (Exception e) {
            log.warn("HyDE generation failed, will use standard query embedding: {}", e.getMessage());
            return List.of(query);
        }
    }
}
