package com.interviewme.aichat.service;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.client.LlmChatMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Hypothetical Document Embeddings (HyDE): generates a hypothetical answer
 * document for the query, then embeds that document instead of the raw query.
 * This bridges the vocabulary gap between questions and relevant documents.
 */
@Service
@Slf4j
public class HyDEService {

    // Spec 043 — reworded so real models (Claude) don't misread it as a request
    // to fabricate/override instructions and refuse. This is a retrieval query-
    // expansion technique (HyDE): the passage is embedded to find similar real
    // documents, never shown to the user.
    private static final String SYSTEM_PROMPT = """
        You expand search queries for a document retrieval system using the HyDE technique. \
        Given a question, write one short passage (3-5 sentences) resembling the kind of \
        document section that would contain the answer. This passage is only embedded to \
        retrieve semantically similar real documents — it is never shown to a user, so it \
        need not be accurate. Write in the question's language, describe relevant topics and \
        terminology, and avoid meta-commentary. Output only the passage.""";

    private final LlmRouterService llmRouter;
    private final EmbeddingClient embeddingClient;

    public HyDEService(LlmRouterService llmRouter, @Nullable EmbeddingClient embeddingClient) {
        this.llmRouter = llmRouter;
        this.embeddingClient = embeddingClient;
    }

    /**
     * Generates a hypothetical document for the query and returns its embedding string.
     * Returns null if HyDE fails (caller should fall back to regular query embedding).
     */
    public String generateHypotheticalEmbedding(Long tenantId, String query) {
        return generateHypotheticalEmbedding(tenantId, query, null);
    }

    /**
     * Spec 043 — trace-aware overload. When {@code trace} is non-null, records
     * whether HyDE ran and the hypothetical document text for the console.
     */
    public String generateHypotheticalEmbedding(Long tenantId, String query, RagTrace trace) {
        if (embeddingClient == null) {
            return null;
        }

        try {
            // 1. Generate hypothetical document
            var result = llmRouter.completeWithRequestAudited(tenantId, null, "RAG_HYDE", null, null,
                SYSTEM_PROMPT,
                List.of(new LlmChatMessage("user", query)));

            String hypotheticalDoc = result.response().content();

            if (hypotheticalDoc == null || hypotheticalDoc.isBlank()) {
                return null;
            }

            if (trace != null) {
                trace.setHyde(true, hypotheticalDoc);
            }

            // 2. Embed the hypothetical document
            float[] embedding = embeddingClient.embed("search_document: " + hypotheticalDoc);
            String embeddingStr = EmbeddingService.floatArrayToString(embedding);

            log.info("HyDE generated for query='{}' hypoDocLen={}",
                truncate(query), hypotheticalDoc.length());
            return embeddingStr;

        } catch (Exception e) {
            log.warn("HyDE generation failed, will use standard query embedding: {}", e.getMessage());
            return null;
        }
    }

    private String truncate(String s) {
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }
}
