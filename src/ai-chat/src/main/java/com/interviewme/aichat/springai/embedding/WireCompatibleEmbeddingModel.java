package com.interviewme.aichat.springai.embedding;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.AbstractEmbeddingModel;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-011 (C5) — a Spring AI {@link org.springframework.ai.embedding.EmbeddingModel}
 * that sends exactly the request body {@code c40dbcf}'s hand-written embedding clients sent.
 *
 * <p>Why not the stock {@code OllamaEmbeddingModel} / {@code OpenAiEmbeddingModel}: both
 * always send {@code input} as a JSON array (the stock OpenAI one also adds
 * {@code encoding_format}), while main sent a single text as a plain string and only the
 * batch call ({@code RagasEvaluator}) as an array. The parity rule (spec 053 1.1.0) prefers
 * bypassing a framework default over a wire change, so this model keeps the framework's
 * {@code EmbeddingModel} contract (the {@code VectorStore} adapters and every caller use it)
 * and owns only the HTTP body:
 * <ul>
 *   <li>Ollama: {@code POST {base}/api/embed} {@code {"model", "input", "keep_alive": "10m"}},
 *       vectors from {@code embeddings};</li>
 *   <li>OpenAI-compatible: {@code POST {base}/embeddings} {@code {"model", "input"}} with a
 *       bearer key, vectors from {@code data[].embedding}.</li>
 * </ul>
 * {@link #embed(String)} sends {@code input} as a string (main's {@code embed}); every
 * multi-text call ({@link #call}) sends the list (main's {@code embedBatch}).
 */
public class WireCompatibleEmbeddingModel extends AbstractEmbeddingModel {

    /** The two wire dialects main spoke. */
    public enum Dialect { OLLAMA, OPENAI }

    private final Dialect dialect;
    private final String model;
    private final RestClient restClient;

    public WireCompatibleEmbeddingModel(Dialect dialect, String baseUrl, String apiKey, String model,
                                        RestClient.Builder restClientBuilder) {
        this.dialect = dialect;
        this.model = model;
        RestClient.Builder b = restClientBuilder.baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        if (dialect == Dialect.OPENAI) {
            b = b.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }
        this.restClient = b.build();
    }

    public static WireCompatibleEmbeddingModel ollama(String baseUrl, String model, RestClient.Builder builder) {
        return new WireCompatibleEmbeddingModel(Dialect.OLLAMA, baseUrl, null, model, builder);
    }

    public static WireCompatibleEmbeddingModel openAi(String baseUrl, String apiKey, String model,
                                                      RestClient.Builder builder) {
        return new WireCompatibleEmbeddingModel(Dialect.OPENAI, baseUrl, apiKey, model, builder);
    }

    /** One text, sent as a plain string (main's {@code EmbeddingClient.embed}). */
    @Override
    public float[] embed(String text) {
        return post(text).get(0);
    }

    @Override
    public float[] embed(Document document) {
        return embed(document.getFormattedContent());
    }

    /** Any number of texts, sent as a list (main's {@code EmbeddingClient.embedBatch}). */
    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<float[]> vectors = post(request.getInstructions());
        List<Embedding> out = new ArrayList<>(vectors.size());
        for (int i = 0; i < vectors.size(); i++) {
            out.add(new Embedding(vectors.get(i), i));
        }
        return new EmbeddingResponse(out);
    }

    @Override
    public int dimensions() {
        return 768;
    }

    /** {@code input} is a String or a List of Strings, serialised as given. */
    @SuppressWarnings("unchecked")
    private List<float[]> post(Object input) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("input", input);
        if (dialect == Dialect.OLLAMA) {
            body.put("keep_alive", "10m");
        }
        Map<String, Object> response = restClient.post()
                .uri(dialect == Dialect.OLLAMA ? "/api/embed" : "/embeddings")
                .body(body)
                .retrieve()
                .body(Map.class);
        List<float[]> out = new ArrayList<>();
        if (dialect == Dialect.OLLAMA) {
            for (List<Number> e : (List<List<Number>>) response.get("embeddings")) {
                out.add(toFloats(e));
            }
        } else {
            for (Map<String, Object> item : (List<Map<String, Object>>) response.get("data")) {
                out.add(toFloats((List<Number>) item.get("embedding")));
            }
        }
        return out;
    }

    private static float[] toFloats(List<Number> values) {
        float[] v = new float[values.size()];
        for (int i = 0; i < v.length; i++) {
            v[i] = values.get(i).floatValue();
        }
        return v;
    }
}
