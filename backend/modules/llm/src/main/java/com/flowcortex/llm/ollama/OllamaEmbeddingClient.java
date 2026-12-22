package com.flowcortex.llm.ollama;

import static com.flowcortex.llm.ollama.OllamaModelPort.ioKind;
import static com.flowcortex.llm.ollama.OllamaModelPort.parse;
import static com.flowcortex.llm.ollama.OllamaModelPort.statusKind;

import com.flowcortex.llm.api.EmbeddingProperties;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.gateway.ModelVendor;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link LlmEmbeddingClient} over an Ollama server's OpenAI-compatible {@code /embeddings}: texts go out in
 * batches of at most {@code batchSize}, each cut to {@code maxChars}, and the vectors come back scaled to unit
 * length. No key, no retry, no fallback. Never throws for a provider problem: a batch that fails answers empty
 * for its texts, and the rest of the call stops at that failure. Logs the failure kind and status only: never a
 * text, the answer body or the URL.
 */
public final class OllamaEmbeddingClient implements LlmEmbeddingClient {

    private static final Logger LOG = LoggerFactory.getLogger(OllamaEmbeddingClient.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Raw(int status, byte[] body) {
    }

    /** A batch's vectors, or the kind and status of its failure. */
    private record Batch(List<float[]> vectors, Kind failure, int status) {
    }

    private final OllamaProperties ollama;

    private final EmbeddingProperties embedding;

    private final RestClient restClient;

    OllamaEmbeddingClient(OllamaProperties ollama, EmbeddingProperties embedding, RestClient restClient) {
        this.ollama = ollama;
        this.embedding = embedding;
        this.restClient = restClient;
    }

    /** The client over the module's HTTP client, whose every call gives up after the embedding timeout. */
    public static OllamaEmbeddingClient create(OllamaProperties ollama, EmbeddingProperties embedding,
            HttpClient http) {
        return new OllamaEmbeddingClient(ollama, embedding, OllamaConfig.restClient(http, embedding.timeout()));
    }

    @Override
    public Optional<float[]> embed(String text, String taskType) {
        return embedAll(List.of(text == null ? "" : text), taskType).getFirst();
    }

    @Override
    public List<Optional<float[]>> embedAll(List<String> texts, String taskType) {
        List<Optional<float[]>> out = new ArrayList<>(Collections.nCopies(texts.size(), Optional.empty()));
        if (!ollama.hasBaseUrl()) {
            if (texts.stream().anyMatch(OllamaEmbeddingClient::usable)) {
                LOG.warn("ollama.embed failed kind={} reason=missing_base_url", Kind.REJECTED);
            }
            return out;
        }
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            if (usable(texts.get(i))) {
                positions.add(i);
            }
        }
        for (int from = 0; from < positions.size(); from += embedding.batchSize()) {
            List<Integer> chunk = positions.subList(from, Math.min(positions.size(), from + embedding.batchSize()));
            Batch batch = send(chunk.stream().map(texts::get).map(this::clip).toList());
            if (batch.failure() != null) {
                LOG.warn("ollama.embed failed kind={} status={}", batch.failure(), batch.status());
                return out;
            }
            for (int i = 0; i < chunk.size(); i++) {
                out.set(chunk.get(i), Optional.of(batch.vectors().get(i)));
            }
        }
        return out;
    }

    @Override
    public boolean configured() {
        return ollama.hasBaseUrl();
    }

    @Override
    public String model() {
        return embedding.model();
    }

    @Override
    public int batchSize() {
        return embedding.batchSize();
    }

    private static boolean usable(String text) {
        return text != null && !text.isBlank();
    }

    private String clip(String text) {
        return text.length() > embedding.maxChars() ? text.substring(0, embedding.maxChars()) : text;
    }

    private Batch send(List<String> inputs) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", ModelVendor.wireModel(embedding.model()));
        ArrayNode input = body.putArray("input");
        inputs.forEach(input::add);
        body.put("encoding_format", "float");
        byte[] bytes = JSON.writeValueAsBytes(body);
        Raw raw;
        try {
            raw = restClient.post()
                    .uri(ollama.endpoint() + "/embeddings")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(bytes)
                    .exchange((request, response) -> new Raw(response.getStatusCode().value(),
                            response.getBody().readAllBytes()));
        } catch (RestClientException ex) {
            return new Batch(null, ioKind(ex), 0);
        }
        Kind kind = statusKind(raw.status());
        if (kind != null) {
            return new Batch(null, kind, raw.status());
        }
        return read(raw, inputs.size());
    }

    /** The vectors of the {@code data} items, placed by their {@code index}, each scaled to unit length. */
    private static Batch read(Raw raw, int expected) {
        JsonNode root = parse(raw.body());
        JsonNode data = root == null ? null : root.path("data");
        if (data == null || !data.isArray() || data.size() != expected) {
            return malformed(raw);
        }
        float[][] placed = new float[expected][];
        for (int position = 0; position < expected; position++) {
            JsonNode item = data.get(position);
            int index = item.path("index").asInt(position);
            float[] vector = index < 0 || index >= expected || placed[index] != null
                    ? null : unitVector(item.path("embedding"));
            if (vector == null) {
                return malformed(raw);
            }
            placed[index] = vector;
        }
        return new Batch(List.of(placed), null, raw.status());
    }

    private static Batch malformed(Raw raw) {
        return new Batch(null, Kind.UPSTREAM, raw.status());
    }

    /** The numbers scaled to length 1 (a zero vector stays zero), or null when any is missing or not finite. */
    private static float[] unitVector(JsonNode values) {
        if (!values.isArray() || values.isEmpty()) {
            return null;
        }
        float[] vector = new float[values.size()];
        double squares = 0;
        for (int i = 0; i < vector.length; i++) {
            JsonNode value = values.get(i);
            if (!value.isNumber() || !Float.isFinite((float) value.asDouble())) {
                return null;
            }
            vector[i] = (float) value.asDouble();
            squares += (double) vector[i] * vector[i];
        }
        double length = Math.sqrt(squares);
        if (length > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) (vector[i] / length);
            }
        }
        return vector;
    }
}
