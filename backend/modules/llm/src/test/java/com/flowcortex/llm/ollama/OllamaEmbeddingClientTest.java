package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.flowcortex.llm.api.EmbeddingProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class OllamaEmbeddingClientTest {

    private static final String BASE = "http://ollama.test/v1";
    private static final String URL = BASE + "/embeddings";
    private static final String MODEL = "ollama/bge-m3";
    private static final String DOC = "RETRIEVAL_DOCUMENT";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final List<MockClientHttpRequest> sent = new ArrayList<>();

    private OllamaEmbeddingClient client(String baseUrl, int maxChars, int batchSize) {
        return new OllamaEmbeddingClient(new OllamaProperties(baseUrl),
                new EmbeddingProperties(MODEL, Duration.ofSeconds(5), maxChars, batchSize), builder.build());
    }

    private OllamaEmbeddingClient client() {
        return client(BASE, 2000, 16);
    }

    private void ollamaAnswers(HttpStatus status, String body) {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(request -> sent.add((MockClientHttpRequest) request))
                .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private JsonNode sentBody(int call) {
        return JSON.readTree(sent.get(call).getBodyAsString());
    }

    private static String data(String... indexAndVector) {
        StringBuilder out = new StringBuilder("{\"data\":[");
        for (int i = 0; i < indexAndVector.length; i += 2) {
            out.append(i == 0 ? "" : ",").append("{\"index\":").append(indexAndVector[i])
                    .append(",\"embedding\":").append(indexAndVector[i + 1]).append('}');
        }
        return out.append("],\"model\":\"bge-m3\",\"usage\":{\"prompt_tokens\":9,\"total_tokens\":9}}").toString();
    }

    private static double norm(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += (double) v * v;
        }
        return Math.sqrt(sum);
    }

    @Test
    void theRequestPostsTheBareTagAnInputArrayAndNoAuthorization() {
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0,0.0]"));

        Optional<float[]> vector = client().embed("Java developer", DOC);

        assertThat(vector).isPresent();
        JsonNode body = sentBody(0);
        assertThat(body.path("model").asString()).isEqualTo("bge-m3");
        assertThat(body.path("input").isArray()).isTrue();
        assertThat(body.path("input")).hasSize(1);
        assertThat(body.path("input").path(0).asString()).isEqualTo("Java developer");
        assertThat(body.path("encoding_format").asString()).isEqualTo("float");
        assertThat(sent.get(0).getHeaders().containsHeader("Authorization")).isFalse();
        assertThat(sent.get(0).getURI().toString()).isEqualTo(URL);
        server.verify();
    }

    @Test
    void aBatchOfThreeIsOneRequestAndComesBackInTextOrderAsUnitVectors() {
        // The answer lists the items out of order: the index decides which text a vector belongs to.
        ollamaAnswers(HttpStatus.OK, data("2", "[0.0,0.0,5.0]", "0", "[3.0,4.0,0.0]", "1", "[0.0,2.0,0.0]"));

        List<Optional<float[]>> vectors = client().embedAll(List.of("a", "b", "c"), DOC);

        assertThat(sent).hasSize(1);
        assertThat(sentBody(0).path("input")).hasSize(3);
        assertThat(vectors).hasSize(3).allSatisfy(v -> assertThat(v).isPresent());
        assertThat(vectors.get(0).get()).containsExactly(0.6f, 0.8f, 0.0f);
        assertThat(vectors.get(1).get()).containsExactly(0.0f, 1.0f, 0.0f);
        assertThat(vectors.get(2).get()).containsExactly(0.0f, 0.0f, 1.0f);
        assertThat(vectors).allSatisfy(v -> assertThat(norm(v.get())).isBetween(0.999999, 1.000001));
        server.verify();
    }

    @Test
    void aZeroVectorStaysZero() {
        ollamaAnswers(HttpStatus.OK, data("0", "[0.0,0.0]"));

        assertThat(client().embed("a", DOC).orElseThrow()).containsExactly(0.0f, 0.0f);
    }

    @Test
    void aLongTextIsCutToTheClipLimitBeforeItIsSent() {
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0]"));

        client(BASE, 10, 16).embed("abcdefghijklmnopqrstuvwxy", DOC);

        assertThat(sentBody(0).path("input").path(0).asString()).isEqualTo("abcdefghij");
    }

    @Test
    void moreTextsThanTheBatchSizeGoOutInBatches() {
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0]", "1", "[1.0]"));
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0]"));

        List<Optional<float[]>> vectors = client(BASE, 2000, 2).embedAll(List.of("a", "b", "c"), DOC);

        assertThat(sent).hasSize(2);
        assertThat(sentBody(0).path("input")).hasSize(2);
        assertThat(sentBody(1).path("input")).hasSize(1);
        assertThat(vectors).hasSize(3).allSatisfy(v -> assertThat(v).isPresent());
        server.verify();
    }

    @Test
    void aBlankTextIsNotSentAndItsEntryIsEmpty() {
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0]"));

        List<Optional<float[]>> vectors = client().embedAll(List.of("a", "  ", ""), DOC);

        assertThat(sentBody(0).path("input")).hasSize(1);
        assertThat(vectors).hasSize(3);
        assertThat(vectors.get(0)).isPresent();
        assertThat(vectors.get(1)).isEmpty();
        assertThat(vectors.get(2)).isEmpty();
    }

    @Test
    void aCountMismatchFailsTheWholeBatch(CapturedOutput output) {
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0]"));

        List<Optional<float[]>> vectors = client().embedAll(List.of("a", "b"), DOC);

        assertThat(vectors).hasSize(2).allSatisfy(v -> assertThat(v).isEmpty());
        assertThat(output).contains("ollama.embed failed kind=UPSTREAM");
    }

    @Test
    void aNonNumericOrNonFiniteElementFailsTheBatch(CapturedOutput output) {
        ollamaAnswers(HttpStatus.OK, data("0", "[1.0,\"oops\"]"));
        ollamaAnswers(HttpStatus.OK, data("0", "[1e40,1.0]"));

        assertThat(client().embed("a", DOC)).isEmpty();
        assertThat(client().embed("a", DOC)).isEmpty();
        assertThat(output.getAll().split("ollama.embed failed kind=UPSTREAM", -1)).hasSize(3);
    }

    @Test
    void aMalformedAnswerFailsAsUpstream(CapturedOutput output) {
        ollamaAnswers(HttpStatus.OK, "not json");

        assertThat(client().embed("a", DOC)).isEmpty();
        assertThat(output).contains("ollama.embed failed kind=UPSTREAM");
    }

    @ParameterizedTest
    @CsvSource({"404,REJECTED", "429,QUOTA_EXCEEDED", "500,UPSTREAM", "503,UPSTREAM"})
    void aStatusFailureIsReportedWithTheSharedKindAndNotRetried(int status, String kind, CapturedOutput output) {
        ollamaAnswers(HttpStatus.valueOf(status), "{\"error\":\"secret-body\"}");

        assertThat(client().embed("a", DOC)).isEmpty();

        assertThat(output).contains("ollama.embed failed kind=" + kind + " status=" + status);
        assertThat(output).doesNotContain("secret-body");
        server.verify();
    }

    @Test
    void aRefusedConnectionIsUnreachable(CapturedOutput output) {
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("refused")));

        assertThat(client().embed("a", DOC)).isEmpty();

        assertThat(output).contains("ollama.embed failed kind=UNREACHABLE");
    }

    @Test
    void aSocketTimeoutIsATimeout(CapturedOutput output) {
        server.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("slow")));

        assertThat(client().embed("a", DOC)).isEmpty();

        assertThat(output).contains("ollama.embed failed kind=TIMEOUT");
    }

    @Test
    void aBatchStopsAtTheFirstFailedRequest() {
        ollamaAnswers(HttpStatus.INTERNAL_SERVER_ERROR, "");

        List<Optional<float[]>> vectors = client(BASE, 2000, 1).embedAll(List.of("a", "b", "c"), DOC);

        assertThat(vectors).hasSize(3).allSatisfy(v -> assertThat(v).isEmpty());
        assertThat(sent).hasSize(1);
        server.verify();
    }

    @Test
    void withoutABaseUrlNothingIsSentAndItIsNotConfigured() {
        OllamaEmbeddingClient unconfigured = client("", 2000, 16);

        assertThat(unconfigured.configured()).isFalse();
        assertThat(unconfigured.embed("a", DOC)).isEmpty();
        assertThat(unconfigured.embedAll(List.of("a", "b"), DOC)).hasSize(2).allSatisfy(v -> assertThat(v).isEmpty());
        server.verify();
    }

    @Test
    void withABaseUrlItIsConfiguredAndNamesItsModel() {
        assertThat(client().configured()).isTrue();
        assertThat(client().model()).isEqualTo(MODEL);
    }

    @Test
    void itTellsCallersItsBatchSize() {
        assertThat(client("http://ollama.test/v1", 2000, 7).batchSize()).isEqualTo(7);
    }

    @Test
    void neitherTheTextNorTheUrlIsLoggedOnAFailure(CapturedOutput output) {
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("refused " + URL)));
        ollamaAnswers(HttpStatus.INTERNAL_SERVER_ERROR, "");

        client().embed("secret-cv-text", DOC);
        client().embed("secret-cv-text", DOC);

        assertThat(output.getAll()).contains("ollama.embed failed").doesNotContain("secret-cv-text")
                .doesNotContain("ollama.test");
    }

    @Test
    void aCallWithNoAnswerWithinTheEmbeddingTimeoutFailsAsATimeout(CapturedOutput output) throws IOException {
        HttpServer silent = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        silent.createContext("/v1/embeddings", exchange -> {
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        silent.start();
        try {
            OllamaEmbeddingClient real = OllamaEmbeddingClient.create(
                    new OllamaProperties("http://127.0.0.1:" + silent.getAddress().getPort() + "/v1"),
                    new EmbeddingProperties(MODEL, Duration.ofMillis(300), 2000, 16), HttpClient.newHttpClient());

            assertThat(real.embed("a", DOC)).isEmpty();

            assertThat(output).contains("ollama.embed failed kind=TIMEOUT");
        } finally {
            silent.stop(0);
        }
    }
}
