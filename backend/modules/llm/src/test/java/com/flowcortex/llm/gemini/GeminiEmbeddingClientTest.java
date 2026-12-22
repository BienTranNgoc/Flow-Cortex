package com.flowcortex.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@ExtendWith(OutputCaptureExtension.class)
class GeminiEmbeddingClientTest {

    private static final String ENDPOINT =
            "https://llm.test/v1beta/models/" + GeminiEmbeddingClient.MODEL + ":embedContent";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final GeminiEmbeddingClient client = new GeminiEmbeddingClient(
            new GeminiProperties("test-key", URI.create("https://llm.test/v1beta"),
                    Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(20)),
            builder.build());

    private static String vectorJson(int count, String firstElement) {
        String rest = IntStream.range(1, count)
                .mapToObj(i -> "0.25")
                .collect(Collectors.joining(","));
        String elements = count <= 1 ? firstElement : firstElement + "," + rest;
        return "{\"embedding\":{\"values\":[" + elements + "]}}";
    }

    @Test
    void parsesValid768DimensionVector() {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(vectorJson(GeminiEmbeddingClient.DIMENSIONS, "0.5"), MediaType.APPLICATION_JSON));

        Optional<float[]> vector = client.embed("Java developer", "RETRIEVAL_QUERY");

        assertThat(vector).isPresent();
        assertThat(vector.get()).hasSize(GeminiEmbeddingClient.DIMENSIONS);
        assertThat(vector.get()[0]).isEqualTo(0.5f);
        assertThat(vector.get()[1]).isEqualTo(0.25f);
        server.verify();
    }

    @Test
    void rejectsVectorWithWrongDimension(CapturedOutput output) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"embedding\":{\"values\":[0.1,0.2,0.3]}}", MediaType.APPLICATION_JSON));

        Optional<float[]> vector = client.embed("Java developer", "RETRIEVAL_QUERY");

        assertThat(vector).isEmpty();
        assertThat(output).contains("gemini.embed");
        server.verify();
    }

    @Test
    void rejectsVectorContainingNonNumericElement(CapturedOutput output) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(vectorJson(GeminiEmbeddingClient.DIMENSIONS, "\"oops\""),
                        MediaType.APPLICATION_JSON));

        Optional<float[]> vector = client.embed("Java developer", "RETRIEVAL_QUERY");

        assertThat(vector).isEmpty();
        assertThat(output).contains("gemini.embed");
        server.verify();
    }

    @Test
    void rejectsVectorContainingNonFiniteElement(CapturedOutput output) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(vectorJson(GeminiEmbeddingClient.DIMENSIONS, "1e40"),
                        MediaType.APPLICATION_JSON));

        Optional<float[]> vector = client.embed("Java developer", "RETRIEVAL_QUERY");

        assertThat(vector).isEmpty();
        assertThat(output).contains("gemini.embed");
        server.verify();
    }

    @Test
    void theDefaultModelIsGeminiEmbedding001At768DimensionsAndIsNamedByModel() {
        java.util.concurrent.atomic.AtomicReference<org.springframework.mock.http.client.MockClientHttpRequest> sent =
                new java.util.concurrent.atomic.AtomicReference<>();
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andExpect(request -> sent.set((org.springframework.mock.http.client.MockClientHttpRequest) request))
                .andRespond(withSuccess(vectorJson(GeminiEmbeddingClient.DIMENSIONS, "0.5"), MediaType.APPLICATION_JSON));

        assertThat(client.model()).isEqualTo("gemini-embedding-001");
        assertThat(client.embed("Java developer", "RETRIEVAL_QUERY")).isPresent();

        assertThat(sent.get().getBodyAsString()).contains("\"model\":\"models/gemini-embedding-001\"")
                .contains("\"outputDimensionality\":768");
    }

    @Test
    void aConfiguredModelIsUsedInTheUrlAndTheBodyAndNamedByModel() {
        java.util.concurrent.atomic.AtomicReference<org.springframework.mock.http.client.MockClientHttpRequest> sent =
                new java.util.concurrent.atomic.AtomicReference<>();
        server.expect(requestTo("https://llm.test/v1beta/models/gemini-embedding-002:embedContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> sent.set((org.springframework.mock.http.client.MockClientHttpRequest) request))
                .andRespond(withSuccess(vectorJson(GeminiEmbeddingClient.DIMENSIONS, "0.5"), MediaType.APPLICATION_JSON));
        GeminiEmbeddingClient custom = new GeminiEmbeddingClient(
                new GeminiProperties("test-key", URI.create("https://llm.test/v1beta"),
                        Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(20)),
                builder.build(), "gemini-embedding-002");

        assertThat(custom.model()).isEqualTo("gemini-embedding-002");
        assertThat(custom.embed("Java developer", "RETRIEVAL_QUERY")).isPresent();

        assertThat(sent.get().getBodyAsString()).contains("\"model\":\"models/gemini-embedding-002\"");
        server.verify();
    }

    @Test
    void returnsEmptyAndLogsWarningOnHttpFailure(CapturedOutput output) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withServerError());

        Optional<float[]> vector = client.embed("Java developer", "RETRIEVAL_QUERY");

        assertThat(vector).isEmpty();
        assertThat(output).contains("gemini.embed failed");
        server.verify();
    }

    @Test
    void handlesUnconfiguredBlankTextClippingTaskTypeAndMalformedBodies() {
        assertThat(client.configured()).isTrue();
        assertThat(client.embed(null, "RETRIEVAL_QUERY")).isEmpty();
        assertThat(client.embed("   ", "RETRIEVAL_QUERY")).isEmpty();

        GeminiEmbeddingClient unconfigured = new GeminiEmbeddingClient(
                new GeminiProperties("", URI.create("https://llm.test/v1beta"),
                        Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(20)),
                builder.build());
        assertThat(unconfigured.configured()).isFalse();
        assertThat(unconfigured.embed("hello", null)).isEmpty();

        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(vectorJson(GeminiEmbeddingClient.DIMENSIONS, "0.5"), MediaType.APPLICATION_JSON));
        assertThat(client.embed("a".repeat(8_500), null)).isPresent();
        server.verify();
        server.reset();

        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        assertThat(client.embed("text", "   ")).isEmpty();
        server.verify();
        server.reset();

        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"embedding\":{\"values\":\"not-an-array\"}}", MediaType.APPLICATION_JSON));
        assertThat(client.embed("text", "")).isEmpty();
        server.verify();
        server.reset();

        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{bad-json", MediaType.APPLICATION_JSON));
        assertThat(client.embed("text", "RETRIEVAL_DOCUMENT")).isEmpty();

        server.verify();
    }
}
