package com.flowcortex.llm.gemini;

import com.flowcortex.llm.api.LlmEmbeddingClient;
import com.flowcortex.llm.gemini.GeminiAttempts.Attempt;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class GeminiEmbeddingClient implements LlmEmbeddingClient {

    static final String MODEL = "gemini-embedding-001";
    static final int DIMENSIONS = 768;
    private static final int MAX_TEXT_CHARS = 8_000;
    private static final Logger LOG = LoggerFactory.getLogger(GeminiEmbeddingClient.class);

    private final GeminiProperties properties;
    private final RestClient client;

    GeminiEmbeddingClient(GeminiProperties properties, RestClient client) {
        this.properties = properties;
        this.client = client;
    }

    @Override
    public Optional<float[]> embed(String text, String taskType) {
        if (!properties.hasApiKey() || text == null || text.isBlank()) {
            return Optional.empty();
        }
        String clipped = text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) : text;
        byte[] body = GeminiAttempts.JSON.writeValueAsBytes(requestBody(clipped, taskType));
        Attempt sent = GeminiAttempts.send(client, properties.apiKey(), body,
                properties.endpoint() + "/models/{model}:embedContent", MODEL);
        if (!sent.ok()) {
            LOG.debug("gemini.embed failed kind={} status={}", sent.kind(), sent.status());
            return Optional.empty();
        }
        return parseVector(sent.body());
    }

    @Override
    public boolean configured() {
        return properties.hasApiKey();
    }

    private static ObjectNode requestBody(String text, String taskType) {
        ObjectNode root = GeminiAttempts.JSON.createObjectNode();
        root.put("model", "models/" + MODEL);
        root.putObject("content").putArray("parts").addObject().put("text", text);
        if (taskType != null && !taskType.isBlank()) {
            root.put("taskType", taskType);
        }
        root.put("outputDimensionality", DIMENSIONS);
        return root;
    }

    private static Optional<float[]> parseVector(byte[] rawBody) {
        if (rawBody == null || rawBody.length == 0) {
            return Optional.empty();
        }
        try {
            JsonNode values = GeminiAttempts.JSON.readTree(rawBody).path("embedding").path("values");
            if (!values.isArray() || values.isEmpty()) {
                return Optional.empty();
            }
            float[] vector = new float[values.size()];
            for (int i = 0; i < values.size(); i++) {
                vector[i] = (float) values.get(i).asDouble(0.0);
            }
            return Optional.of(vector);
        } catch (RuntimeException ex) {
            LOG.debug("gemini.embed unparseable response");
            return Optional.empty();
        }
    }
}
