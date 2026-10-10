package com.interviewme.aichat.lc4j.embedding;

import com.interviewme.aichat.lc4j.model.Lc4jHttpTimeouts;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 L-011 (C5) — the platform embedding model as a LangChain4j {@link EmbeddingModel} whose
 * HTTP request is byte-for-byte the pre-053 one (owner review 1.1.0: identical requests to
 * {@code c40dbcf}).
 *
 * <p>Why not the stock {@code OllamaEmbeddingModel} / {@code OpenAiEmbeddingModel}: they always send
 * {@code "input"} as a list (also for one text) and the Ollama one drops {@code keep_alive: 10m},
 * so every embedding request would differ from main's. Here a single segment is sent as
 * {@code "input": "<text>"} and several as a list, with main's extra fields:
 * <ul>
 *   <li>Ollama: {@code POST /api/embed {model, input, keep_alive: "10m"}};</li>
 *   <li>OpenAI: {@code POST /embeddings {model, input}} (no {@code dimensions}), bearer key.</li>
 * </ul>
 * Same transport timeouts as main ({@code AI_CLIENT_CONNECT_TIMEOUT_MS} / {@code _READ_}).
 * {@link #dimension()} is configured, never probed (the interface default would embed a test text).
 */
public final class RestEmbeddingModel implements EmbeddingModel {

    public enum Flavor { OLLAMA, OPENAI }

    private final Flavor flavor;
    private final String model;
    private final int dimension;
    private final RestClient restClient;

    private RestEmbeddingModel(Flavor flavor, String baseUrl, String apiKey, String model, int dimension) {
        this.flavor = flavor;
        this.model = model;
        this.dimension = dimension;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Lc4jHttpTimeouts.connectTimeout());
        factory.setReadTimeout(Lc4jHttpTimeouts.readTimeout());
        RestClient.Builder builder = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        if (flavor == Flavor.OPENAI) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
        }
        this.restClient = builder.build();
    }

    public static RestEmbeddingModel ollama(String baseUrl, String model, int dimension) {
        return new RestEmbeddingModel(Flavor.OLLAMA, baseUrl, null, model, dimension);
    }

    public static RestEmbeddingModel openAi(String baseUrl, String apiKey, String model, int dimension) {
        return new RestEmbeddingModel(Flavor.OPENAI, baseUrl, apiKey, model, dimension);
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
        Object input = segments.size() == 1
                ? segments.get(0).text()
                : segments.stream().map(TextSegment::text).toList();
        List<float[]> vectors = flavor == Flavor.OLLAMA ? ollama(input) : openAi(input);
        List<Embedding> out = new ArrayList<>(vectors.size());
        for (float[] v : vectors) {
            out.add(Embedding.from(v));
        }
        return Response.from(out);
    }

    @SuppressWarnings("unchecked")
    private List<float[]> ollama(Object input) {
        Map<String, Object> body = Map.of("model", model, "input", input, "keep_alive", "10m");
        Map<String, Object> response = restClient.post().uri("/api/embed").body(body).retrieve().body(Map.class);
        List<List<Number>> embeddings = (List<List<Number>>) response.get("embeddings");
        List<float[]> out = new ArrayList<>();
        for (List<Number> e : embeddings) {
            out.add(toFloats(e));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<float[]> openAi(Object input) {
        Map<String, Object> body = Map.of("model", model, "input", input);
        Map<String, Object> response = restClient.post().uri("/embeddings").body(body).retrieve().body(Map.class);
        List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
        List<float[]> out = new ArrayList<>();
        for (Map<String, Object> item : data) {
            out.add(toFloats((List<Number>) item.get("embedding")));
        }
        return out;
    }

    private static float[] toFloats(List<Number> values) {
        float[] arr = new float[values.size()];
        for (int i = 0; i < values.size(); i++) {
            arr[i] = values.get(i).floatValue();
        }
        return arr;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public String modelName() {
        return model;
    }
}
