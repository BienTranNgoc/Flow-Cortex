package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The text price admin routes against the real, fully-wired app, with credits at their default (off): who may
 * list and change a price, what a change writes and audits, what is refused with no row touched, and the 409
 * of a row dated around now. Every {@code text} row is removed around each test because the Postgres container
 * is shared across IT classes.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "flowcortex.llm.gemini.api-key=text-prices-it-key")
@AutoConfigureTestRestTemplate
class TextPricesAdminIT extends AbstractPostgresBootTest {

    private static final String PASSWORD = "correct-password-1";
    private static final String PATH = "/api/v1/admin/ai/text-prices";
    private static final String FLASH = "gemini-3.8-flash";
    private static final String LITE = "gemini-3.5-flash-lite";

    /** A request body the route refuses, and the one field its 400 must name. */
    private record Malformed(String field, String json) {
    }

    @Autowired
    private UserService userService;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void noTextRows() {
        jdbc.update("DELETE FROM rate_card WHERE rate_card_ref = 'text'");
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private UserView seedAdmin(String label) {
        return userService.createInitialAdmin(uniqueEmail(label), PASSWORD, label);
    }

    private String loginAs(UserView user) {
        ResponseEntity<Map> response = restTemplate.postForEntity("/api/v1/auth/login",
                Map.of("email", user.email(), "password", PASSWORD), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) response.getBody().get("accessToken");
    }

    private String staffToken(String label, String role) {
        UserView admin = seedAdmin(label + "-owner");
        return loginAs(userService.createUser(admin.id(), uniqueEmail(label), PASSWORD, label, role));
    }

    private <T> ResponseEntity<T> get(String token, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return restTemplate.exchange(PATH, HttpMethod.GET, new HttpEntity<>(headers), type);
    }

    private <T> ResponseEntity<T> put(String token, String json, Class<T> type) {
        return put(token, json, null, type);
    }

    private <T> ResponseEntity<T> put(String token, String json, String language, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (language != null) {
            headers.set(HttpHeaders.ACCEPT_LANGUAGE, language);
        }
        return restTemplate.exchange(PATH, HttpMethod.PUT, new HttpEntity<>(json, headers), type);
    }

    private static String body(String model, String direction, String price, String markup) {
        return "{\"modelKey\":\"" + model + "\",\"direction\":\"" + direction + "\",\"creditsPerMillion\":" + price
                + ",\"markupPct\":" + markup + "}";
    }

    private void insertRow(String model, String unit, String price, String markup, Instant from, Instant to) {
        jdbc.update("INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key,"
                + " credits_per_unit, markup_pct, effective_from, effective_to) VALUES (?, 'text', ?, 'gemini', ?, ?,"
                + " ?, ?, ?)", UUID.randomUUID(), unit, model, new BigDecimal(price), new BigDecimal(markup),
                Timestamp.from(from), to == null ? null : Timestamp.from(to));
    }

    private List<Map<String, Object>> textRows() {
        return jdbc.queryForList("SELECT id, model_key, pricing_unit, provider_key, credits_per_unit, markup_pct,"
                + " effective_from, effective_to FROM rate_card WHERE rate_card_ref = 'text' ORDER BY id");
    }

    private List<Map<String, Object>> auditRows(UserView actor) {
        return jdbc.queryForList("SELECT action, resource_type, resource_id, status, error_code,"
                + " change_summary::text AS summary FROM admin_audit_event WHERE actor_user_id = ?"
                + " AND action = 'text_price.update'", actor.id());
    }

    private static double number(Object value) {
        return ((Number) value).doubleValue();
    }

    private static Map<String, Object> modelOf(List<Map<String, Object>> list, String modelKey) {
        return list.stream().filter(model -> modelKey.equals(model.get("modelKey"))).findFirst().orElseThrow();
    }

    @Test
    void pricesNotYetEnteredListEveryDescribedModelInIdOrderWithBothDirectionsNull() {
        String token = loginAs(seedAdmin("list-empty"));

        ResponseEntity<List> response = get(token, List.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> models = response.getBody();
        assertThat(models).extracting(model -> model.get("modelKey")).containsExactly(LITE, FLASH,
                OllamaTextSeed.MODEL_KEY, OllamaTextSeed.DEFAULT_MODEL_KEY);
        assertThat(models).allSatisfy(model -> {
            assertThat(model.get("providerKey"))
                    .isEqualTo(((String) model.get("modelKey")).startsWith("ollama/") ? "ollama" : "gemini");
            assertThat(model.get("status")).isNotNull();
            assertThat(model).containsKeys("in", "out");
            assertThat(model.get("in")).isNull();
            assertThat(model.get("out")).isNull();
        });
    }

    @Test
    void theShippedOllamaModelIsListedWithBothPricesAtZero() {
        OllamaTextSeed.reseed(jdbc);
        String token = loginAs(seedAdmin("list-ollama"));

        Map<String, Object> ollama = modelOf(get(token, List.class).getBody(), OllamaTextSeed.MODEL_KEY);

        assertThat(ollama.get("providerKey")).isEqualTo("ollama");
        assertThat(number(((Map<String, Object>) ollama.get("in")).get("creditsPerMillion"))).isZero();
        assertThat(number(((Map<String, Object>) ollama.get("out")).get("creditsPerMillion"))).isZero();
    }

    @Test
    void aPricedDirectionIsListedAndTheOtherStaysNull() {
        String token = loginAs(seedAdmin("list-one"));
        insertRow(FLASH, "per_1m_tokens_in", "2", "0", Instant.now().minus(Duration.ofDays(3)), null);

        ResponseEntity<List> response = get(token, List.class);

        Map<String, Object> flash = modelOf(response.getBody(), FLASH);
        Map<String, Object> in = (Map<String, Object>) flash.get("in");
        assertThat(number(in.get("creditsPerMillion"))).isEqualTo(2.0);
        assertThat(number(in.get("markupPct"))).isZero();
        assertThat(in.get("id")).isNotNull();
        assertThat(in.get("effectiveFrom")).isNotNull();
        assertThat(flash.get("out")).isNull();
        assertThat(modelOf(response.getBody(), LITE).get("in")).isNull();
    }

    @Test
    void aFirstPriceAnswersTheModelAndDirectionIsListedAndAuditedWithItsFourFields() {
        UserView actor = seedAdmin("first-price");
        String token = loginAs(actor);

        ResponseEntity<Map> response = put(token, body(FLASH, "in", "2", "0"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("modelKey", FLASH).containsEntry("direction", "in");
        assertThat(number(response.getBody().get("creditsPerMillion"))).isEqualTo(2.0);
        Map<String, Object> in = (Map<String, Object>) modelOf(get(token, List.class).getBody(), FLASH).get("in");
        assertThat(in.get("id")).isEqualTo(response.getBody().get("id"));
        assertThat(number(in.get("creditsPerMillion"))).isEqualTo(2.0);
        Map<String, Object> row = textRows().getFirst();
        assertThat(row).containsEntry("provider_key", "gemini").containsEntry("pricing_unit", "per_1m_tokens_in");
        assertThat(row.get("effective_to")).isNull();
        List<Map<String, Object>> audit = auditRows(actor);
        assertThat(audit).hasSize(1);
        assertThat(audit.getFirst()).containsEntry("resource_id", FLASH).containsEntry("status", "success");
        assertThat((String) audit.getFirst().get("summary")).contains("modelKey", "direction", "creditsPerMillion",
                "markupPct");
    }

    @Test
    void aNewPriceEndsTheOpenRowAndOpensTheNewOneKeepingHistory() {
        String token = loginAs(seedAdmin("new-price"));
        put(token, body(FLASH, "out", "2", "0"), Map.class);

        ResponseEntity<Map> response = put(token, body(FLASH, "out", "3", "10"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> rows = textRows();
        assertThat(rows).hasSize(2);
        Map<String, Object> ended = rows.stream().filter(row -> row.get("effective_to") != null).findFirst()
                .orElseThrow();
        Map<String, Object> open = rows.stream().filter(row -> row.get("effective_to") == null).findFirst()
                .orElseThrow();
        assertThat(((BigDecimal) ended.get("credits_per_unit")).compareTo(new BigDecimal("2"))).isZero();
        assertThat(((BigDecimal) open.get("credits_per_unit")).compareTo(new BigDecimal("3"))).isZero();
        assertThat(((BigDecimal) open.get("markup_pct")).compareTo(new BigDecimal("10"))).isZero();
        assertThat(open.get("effective_from")).isEqualTo(ended.get("effective_to"));
        assertThat(open.get("id")).isEqualTo(UUID.fromString((String) response.getBody().get("id")));
    }

    @Test
    void theSamePriceAgainAnswersTheRowAndWritesNothing() {
        String token = loginAs(seedAdmin("same-price"));
        insertRow(FLASH, "per_1m_tokens_in", "2", "0", Instant.now().minus(Duration.ofDays(3)), null);
        List<Map<String, Object>> before = textRows();

        ResponseEntity<Map> response = put(token, body(FLASH, "in", "2.000000", "0.00"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("id")).isEqualTo(before.getFirst().get("id").toString());
        assertThat(textRows()).isEqualTo(before);
    }

    @Test
    void anUndescribedModelIsBadRequestOnModelKeyAndWritesNothing() {
        String token = loginAs(seedAdmin("unknown-model"));

        ResponseEntity<Map> response = put(token, body("gpt-5", "in", "2", "0"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) response.getBody().get("errors")).containsOnlyKeys("modelKey");
        assertThat(textRows()).isEmpty();
    }

    @Test
    void aMalformedBodyIsBadRequestNamingTheFieldAndWritesNothing() {
        String token = loginAs(seedAdmin("malformed"));

        List<Malformed> malformed = List.of(
                new Malformed("direction", body(FLASH, "cached", "2", "0")),
                new Malformed("creditsPerMillion", body(FLASH, "in", "-1", "0")),
                new Malformed("creditsPerMillion", body(FLASH, "in", "0.0000001", "0")),
                new Malformed("creditsPerMillion", body(FLASH, "in", "100000000", "0")),
                new Malformed("markupPct", body(FLASH, "in", "2", "1.005")),
                new Malformed("markupPct", body(FLASH, "in", "2", "10000")),
                new Malformed("markupPct", body(FLASH, "in", "2", "-0.01")));

        for (Malformed bad : malformed) {
            ResponseEntity<Map> response = put(token, bad.json(), Map.class);

            assertThat(response.getStatusCode()).as(bad.json()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat((Map<String, Object>) response.getBody().get("errors")).as(bad.json())
                    .containsOnlyKeys(bad.field());
        }
        ResponseEntity<Map> absent = put(token, "{\"modelKey\":\"" + FLASH + "\",\"direction\":\"in\"}", Map.class);
        assertThat(absent.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) absent.getBody().get("errors")).containsOnlyKeys("creditsPerMillion",
                "markupPct");
        assertThat(textRows()).isEmpty();
    }

    @Test
    void theLargestAllowedPriceAndMarkupAreAccepted() {
        String token = loginAs(seedAdmin("largest"));

        ResponseEntity<Map> response = put(token, body(LITE, "out", "99999999.999999", "9999.99"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(textRows()).hasSize(1);
    }

    @Test
    void anOpenRowDatedAfterNowIsConflictInBothLanguagesAndWritesNothing() {
        String token = loginAs(seedAdmin("conflict"));
        insertRow(FLASH, "per_1m_tokens_in", "2", "0", Instant.now().plus(Duration.ofDays(3)), null);
        List<Map<String, Object>> before = textRows();

        ResponseEntity<Map> english = put(token, body(FLASH, "in", "3", "0"), "en", Map.class);
        ResponseEntity<Map> vietnamese = put(token, body(FLASH, "in", "3", "0"), "vi", Map.class);

        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(english.getBody()).containsEntry("code", "text_price_conflict").containsEntry("detail",
                "The price changed while you were saving it. Reload and try again.");
        assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(vietnamese.getBody()).containsEntry("detail",
                "Giá vừa được thay đổi trong lúc bạn lưu. Hãy tải lại và thử lại.");
        assertThat(textRows()).isEqualTo(before);
    }

    @Test
    void aClosedRowEndingAfterNowWithNoOpenRowIsConflict() {
        String token = loginAs(seedAdmin("closed-future"));
        insertRow(FLASH, "per_1m_tokens_out", "2", "0", Instant.now().minus(Duration.ofDays(5)),
                Instant.now().plus(Duration.ofDays(5)));
        List<Map<String, Object>> before = textRows();

        ResponseEntity<Map> response = put(token, body(FLASH, "out", "3", "0"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).containsEntry("code", "text_price_conflict");
        assertThat(textRows()).isEqualTo(before);
    }

    @Test
    void twoAdminsChangingOnePriceAtOnceLeaveOneOpenRowAndAnyRefusalIsConflict() throws Exception {
        String first = loginAs(seedAdmin("race-a"));
        String second = loginAs(seedAdmin("race-b"));
        insertRow(FLASH, "per_1m_tokens_in", "2", "0", Instant.now().minus(Duration.ofDays(3)), null);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<ResponseEntity<Map>>> calls = new ArrayList<>();
        calls.add(() -> {
            start.await();
            return put(first, body(FLASH, "in", "3", "0"), Map.class);
        });
        calls.add(() -> {
            start.await();
            return put(second, body(FLASH, "in", "4", "0"), Map.class);
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ResponseEntity<Map>>> futures = new ArrayList<>();
            for (Callable<ResponseEntity<Map>> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<HttpStatus> statuses = new ArrayList<>();
            for (Future<ResponseEntity<Map>> future : futures) {
                ResponseEntity<Map> response = future.get();
                statuses.add(HttpStatus.valueOf(response.getStatusCode().value()));
                if (response.getStatusCode().value() == HttpStatus.CONFLICT.value()) {
                    assertThat(response.getBody()).containsEntry("code", "text_price_conflict");
                }
            }

            assertThat(statuses).contains(HttpStatus.OK).allMatch(status -> status == HttpStatus.OK
                    || status == HttpStatus.CONFLICT);
            assertThat(textRows().stream().filter(row -> row.get("effective_to") == null)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aViewOnlyRoleListsButCannotChange() {
        String token = staffToken("view-only", "CUSTOMER_SUPPORT");
        jdbc.update("INSERT INTO role_permission (role_code, permission_key) VALUES ('CUSTOMER_SUPPORT', ?)"
                + " ON CONFLICT DO NOTHING", Permission.AI_MODEL_VIEW.key());
        try {
            ResponseEntity<List> list = get(token, List.class);
            ResponseEntity<String> change = put(token, body(FLASH, "in", "2", "0"), String.class);

            assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(change.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(textRows()).isEmpty();
        } finally {
            jdbc.update("DELETE FROM role_permission WHERE role_code = 'CUSTOMER_SUPPORT' AND permission_key = ?",
                    Permission.AI_MODEL_VIEW.key());
        }
    }

    @Test
    void aMemberIsRefusedTheListAndTheChange() {
        String token = staffToken("member", "MEMBER");

        ResponseEntity<String> list = get(token, String.class);
        ResponseEntity<String> change = put(token, body(FLASH, "in", "2", "0"), String.class);

        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(change.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(textRows()).isEmpty();
    }

    @Test
    void noTokenIsUnauthorized() {
        ResponseEntity<String> list = get(null, String.class);
        ResponseEntity<String> change = put(null, body(FLASH, "in", "2", "0"), String.class);

        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(change.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(textRows()).isEmpty();
    }
}
