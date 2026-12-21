package com.flowcortex.app.cvcheck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.cvcheck.application.CvJobFeedSyncJob;
import com.flowcortex.cvcheck.application.CvJobRecommendationService;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Job vectors on {@code ollama/test-embed} with {@code GEMINI_API_KEY} empty: postings stored with Gemini vectors
 * or none are re-embedded by the sync job through an Ollama stand-in and tagged with the new model, and a
 * recommendation then ranks by those vectors. Nothing reaches Gemini. The job feed has no key, so the sync job's
 * run is its prune and its re-embed pass.
 */
@SpringBootTest(properties = {
        "flowcortex.llm.embedding.model=ollama/test-embed",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.cvcheck.serpapi-api-key=",
        "flowcortex.cvcheck.jsearch-api-key=",
        "flowcortex.cvcheck.embed-budget=60s",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
class OllamaEmbeddingIT extends AbstractPostgresBootTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MODEL = "ollama/test-embed";
    private static final String GEMINI_MODEL = "gemini-embedding-001";
    /** Only the marked postings and the query name it, so only they get the shared direction {@link #MARKED}. */
    private static final String MARKER = "Zebrafish";
    private static final float[] MARKED = new float[]{0.6f, 0.8f, 0f};

    private static final Stub OLLAMA = Stub.start();
    /** Any request reaching it fails the test: with no Gemini key no Gemini call may be made. */
    private static final Stub GEMINI = Stub.start();

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) {
        registry.add("flowcortex.llm.ollama.base-url", () -> OLLAMA.baseUrl() + "/v1");
        registry.add("flowcortex.llm.gemini.base-url", () -> GEMINI.baseUrl() + "/v1beta");
    }

    @AfterAll
    static void stopStubs() {
        OLLAMA.stop();
        GEMINI.stop();
    }

    @Autowired
    private CvJobPostingRepository repository;

    @Autowired
    private CvJobFeedSyncJob syncJob;

    @Autowired
    private CvJobRecommendationService recommendations;

    @Autowired
    private JdbcTemplate jdbc;

    private final String source = "emb-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void removeWhatTheTestAdded() {
        jdbc.update("DELETE FROM cv_job_postings WHERE source = ?", source);
    }

    private JobPosting posting(int i, String company, Instant published) {
        return new JobPosting(source, "p-" + i, "Engineer " + i, company, "Remote", "", "", List.of(), "",
                "https://x.test/" + source + "/" + i, published);
    }

    @Test
    void storedPostingsAreReembeddedOnOllamaAndTheRecommendationRanksByTheNewVectors() {
        Instant now = Instant.now();
        List<JobPosting> geminiTagged = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            boolean marked = i < 5;
            // The unmarked postings are newer, so without the semantic part they would come first.
            JobPosting p = posting(i, marked ? MARKER + " Labs" : "Acme " + i, now.minusSeconds(marked ? 3600 : i));
            geminiTagged.add(p.withEmbedding(marked ? MARKED : new float[]{0f, 0f, 1f}, GEMINI_MODEL));
        }
        List<JobPosting> withoutVector = new ArrayList<>();
        for (int i = 40; i < 45; i++) {
            withoutVector.add(posting(i, "Beta " + i, now.minusSeconds(i)));
        }
        String roleKey = "seed " + source;
        repository.upsertForRole(roleKey, geminiTagged, now);
        repository.upsertForRole(roleKey, withoutVector, now);
        OLLAMA.seen().clear();

        syncJob.run();

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT embedding_model AS model, "
                + "array_length(embedding, 1) AS dims, (SELECT sqrt(sum(v * v)) FROM unnest(embedding) v) AS norm "
                + "FROM cv_job_postings WHERE source = ?", source);
        assertThat(rows).hasSize(45).allSatisfy(row -> {
            assertThat(row.get("model")).isEqualTo(MODEL);
            assertThat(row.get("dims")).isEqualTo(3);
            assertThat(((Number) row.get("norm")).doubleValue()).isCloseTo(1.0, within(1e-5));
        });
        assertThat(OLLAMA.seen()).isNotEmpty().allSatisfy(seen -> {
            assertThat(seen.path()).isEqualTo("/v1/embeddings");
            assertThat(seen.authorization()).isNull();
            JsonNode body = JSON.readTree(seen.body());
            assertThat(body.path("model").asString()).isEqualTo("test-embed");
            assertThat(body.path("input").size()).isBetween(1, 16);
        });

        JsonNode payload = ((CvJobRecommendationService.Outcome.Found) recommendations.recommend(
                MARKER + " Engineer", "Middle", List.of(), "Remote", "en")).payload();

        JsonNode jobs = payload.path("jobs");
        assertThat(jobs.size()).isGreaterThanOrEqualTo(5);
        for (int i = 0; i < 5; i++) {
            assertThat(jobs.get(i).path("company").asString()).isEqualTo(MARKER + " Labs");
        }
        assertThat(GEMINI.seen()).isEmpty();
    }

    private record Seen(String path, String authorization, String body) {
    }

    /**
     * An Ollama {@code /v1/embeddings} stand-in: each input naming {@link #MARKER} gets a vector along
     * {@link #MARKED}, any other one along the third axis, both scaled by 5 so the client must normalise them. The
     * items come back in reverse order with their {@code index}, so the client must place them by it.
     */
    private static final class Stub {

        private final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();

        private Stub(HttpServer server) {
            this.server = server;
        }

        static Stub start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                Stub stub = new Stub(server);
                server.createContext("/", stub::answer);
                server.start();
                return stub;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void answer(HttpExchange exchange) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
            ObjectNode answer = JSON.createObjectNode();
            ArrayNode data = answer.putArray("data");
            JsonNode input = JSON.readTree(body).path("input");
            for (int i = input.size() - 1; i >= 0; i--) {
                boolean marked = input.get(i).asString().contains(MARKER);
                ObjectNode item = data.addObject();
                item.put("index", i);
                ArrayNode vector = item.putArray("embedding");
                if (marked) {
                    vector.add(3.0).add(4.0).add(0.0);
                } else {
                    vector.add(0.0).add(0.0).add(5.0);
                }
            }
            byte[] bytes = JSON.writeValueAsBytes(answer);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<Seen> seen() {
            return seen;
        }

        void stop() {
            server.stop(0);
        }
    }
}
