package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestTemplate;

/** The wording memory over HTTP: one wording per phrase, only the owner's, and never more than the limit. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class DubRulesIT extends AbstractWorkflowHttpIT {

    private static final String PATH = "/api/v1/dub-rules";
    private static final String ZH = "家人们";

    @Autowired
    private JdbcTemplate jdbc;

    record RuleView(UUID id, String zh, String vi, boolean declined, Instant createdAt) {
    }

    record ProblemView(int status, String detail, String code) {
    }

    private static Map<String, Object> body(String vi, String... switches) {
        Map<String, Object> body = new HashMap<>(Map.of("zh", ZH, "vi", vi));
        for (String on : switches) {
            body.put(on, true);
        }
        return body;
    }

    private RuleView saved(String token, Map<String, Object> body) {
        ResponseEntity<RuleView> response = send(HttpMethod.POST, PATH, token, body, RuleView.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private ProblemView refused(String token, Map<String, Object> body, HttpStatus status) {
        ResponseEntity<ProblemView> response = send(HttpMethod.POST, PATH, token, body, ProblemView.class);
        assertThat(response.getStatusCode()).isEqualTo(status);
        return response.getBody();
    }

    private List<RuleView> list(String token) {
        ResponseEntity<RuleView[]> response = send(HttpMethod.GET, PATH, token, null, RuleView[].class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return List.of(response.getBody());
    }

    private HttpStatus delete(String token, UUID id) {
        return HttpStatus.valueOf(
                send(HttpMethod.DELETE, PATH + "/" + id, token, null, String.class).getStatusCode().value());
    }

    @Test
    void thePairIsStoredNormalizedAndSavingItAgainKeepsOneEntry() {
        String token = loginAs(newUser("rules-repeat"));

        RuleView first = saved(token, body("  Cả nhà  ơi "));

        assertThat(first.vi()).isEqualTo("cả nhà ơi");
        assertThat(first.declined()).isFalse();
        assertThat(saved(token, body("cả nhà ơi"))).isEqualTo(first);
        assertThat(list(token)).containsExactly(first);
    }

    @Test
    void theSamePairSavedTogetherLeavesOneEntry() {
        String token = loginAs(newUser("rules-together"));

        List<HttpStatus> answers = IntStream.range(0, 6)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> HttpStatus.valueOf(
                        send(HttpMethod.POST, PATH, token, body("cả nhà ơi"), String.class).getStatusCode().value())))
                .toList().stream().map(CompletableFuture::join).toList();

        assertThat(answers).contains(HttpStatus.OK).isSubsetOf(HttpStatus.OK, HttpStatus.CONFLICT);
        assertThat(list(token)).hasSize(1);
    }

    @Test
    void differentWordingsForOnePhraseSavedTogetherLeaveOneEntry() {
        String token = loginAs(newUser("rules-race"));

        List<HttpStatus> answers = List.of("cả nhà ơi", "mọi người ơi", "các bạn ơi", "bà con ơi").stream()
                .map(vi -> CompletableFuture.supplyAsync(() -> HttpStatus.valueOf(
                        send(HttpMethod.POST, PATH, token, body(vi), String.class).getStatusCode().value())))
                .toList().stream().map(CompletableFuture::join).toList();

        assertThat(answers).containsOnlyOnce(HttpStatus.OK).containsOnly(HttpStatus.OK, HttpStatus.CONFLICT);
        assertThat(list(token)).hasSize(1);
    }

    @Test
    void anotherWordingForThePhraseIsAConflictUntilItReplacesTheFirst() {
        String token = loginAs(newUser("rules-replace"));
        saved(token, body("cả nhà ơi"));

        assertThat(refused(token, body("mọi người ơi"), HttpStatus.CONFLICT).detail())
                .isEqualTo("Already remembered as \"cả nhà ơi\".");
        assertThat(list(token)).extracting(RuleView::vi).containsExactly("cả nhà ơi");

        saved(token, body("mọi người ơi", "replace"));
        assertThat(list(token)).extracting(RuleView::vi).containsExactly("mọi người ơi");

        saved(token, body("cả nhà ơi", "replace"));
        assertThat(list(token)).extracting(RuleView::vi).containsExactly("cả nhà ơi");
    }

    @Test
    void aDeclinedPairStandsBesideTheRememberedOneAndCanBeRememberedOrDeletedLater() {
        String token = loginAs(newUser("rules-decline"));
        saved(token, body("cả nhà ơi"));

        RuleView declined = saved(token, body("mọi người ơi", "declined"));

        assertThat(declined.declined()).isTrue();
        assertThat(list(token)).extracting(RuleView::vi).containsExactly("mọi người ơi", "cả nhà ơi");

        RuleView remembered = saved(token, body("mọi người ơi", "replace"));
        assertThat(remembered.id()).isEqualTo(declined.id());
        assertThat(remembered.declined()).isFalse();
        assertThat(list(token)).containsExactly(remembered);

        assertThat(delete(token, remembered.id())).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(list(token)).isEmpty();
        assertThat(delete(token, remembered.id())).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aFullMemoryRefusesANewPhraseButStillReplacesAndDeclines() {
        UserView owner = newUser("rules-full");
        String token = loginAs(owner);
        jdbc.update("INSERT INTO dub_rule (id, owner_id, zh, vi, declined, created_at) SELECT gen_random_uuid(), ?, "
                + "chr(19968 + g) || chr(19968 + g), 'cụm từ', false, now() FROM generate_series(1, 200) g",
                owner.id());

        ProblemView full = refused(token, body("cả nhà ơi"), HttpStatus.UNPROCESSABLE_CONTENT);

        assertThat(full.code()).isEqualTo("MEMORY_FULL");
        assertThat(full.detail()).isEqualTo("Your memory is full (200). Delete one to add another.");
        assertThat(list(token)).hasSize(200);
        String taken = Character.toString(19969).repeat(2);
        assertThat(saved(token, Map.of("zh", taken, "vi", "lời khác", "replace", true)).vi()).isEqualTo("lời khác");
        assertThat(saved(token, body("cả nhà ơi", "declined")).declined()).isTrue();
        assertThat(list(token)).filteredOn(rule -> !rule.declined()).hasSize(200);
    }

    @Test
    void aWordingThatMayNotBeRememberedIsRefusedWithItsCode() {
        String token = loginAs(newUser("rules-refused"));

        for (String vi : List.of("199k", "nồi Sunhouse", "Sunhouse")) {
            assertThat(refused(token, body(vi), HttpStatus.UNPROCESSABLE_CONTENT).code())
                    .as(vi).isEqualTo("WORDING_NOT_ALLOWED");
        }
        assertThat(refused(token, body("a".repeat(41)), HttpStatus.UNPROCESSABLE_CONTENT).code())
                .isEqualTo("WORDING_LENGTH");
        assertThat(refused(token, Map.of("zh", "hello", "vi", "xin chào"), HttpStatus.UNPROCESSABLE_CONTENT).code())
                .isEqualTo("WORDING_LENGTH");
        refused(token, body(" "), HttpStatus.BAD_REQUEST);
        assertThat(list(token)).isEmpty();
    }

    @Test
    void anotherMemberNeitherSeesNorDeletesAnEntryAndMayRememberThePhraseDifferently() {
        String owner = loginAs(newUser("rules-owner"));
        String stranger = loginAs(newUser("rules-stranger"));
        RuleView rule = saved(owner, body("cả nhà ơi"));

        assertThat(list(stranger)).isEmpty();
        assertThat(delete(stranger, rule.id())).isEqualTo(HttpStatus.NOT_FOUND);
        saved(stranger, body("mọi người ơi"));

        assertThat(list(owner)).containsExactly(rule);
    }

    @Test
    void withoutATokenEveryCallIsUnauthorized() {
        String entry = PATH + "/" + UUID.randomUUID();
        String suggestions = "/api/v1/runs/" + UUID.randomUUID() + "/wording-suggestions";

        assertThat(send(HttpMethod.GET, PATH, null, null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(send(HttpMethod.POST, PATH, null, body("cả nhà ơi"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(send(HttpMethod.DELETE, entry, null, null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(send(HttpMethod.GET, suggestions, null, null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /** A client that hands every error answer back, also a 401 to a POST. */
    private <T> ResponseEntity<T> send(HttpMethod method, String path, String token, Object body, Class<T> type) {
        RestTemplate client = new RestTemplate(new JdkClientHttpRequestFactory());
        client.setErrorHandler(response -> false);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return client.exchange(restTemplate.getRootUri() + path, method, new HttpEntity<>(body, headers), type);
    }
}
