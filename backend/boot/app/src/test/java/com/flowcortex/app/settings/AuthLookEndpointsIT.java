package com.flowcortex.app.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

/** The public and admin look endpoints over HTTP against Postgres. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class AuthLookEndpointsIT extends AbstractPostgresBootTest {

    private static final String PUBLIC = "/api/v1/auth-look";
    private static final String ADMIN = "/api/v1/admin/auth-look";
    private static final String PASSWORD = "password123";

    record LoginRequest(String email, String password) {
    }

    record TokenResponse(String accessToken) {
    }

    record Period(UUID id, String look, Instant startsAt, Instant endsAt, String state, int version,
            String updatedBy, Instant updatedAt) {
    }

    record Schedule(Instant serverTime, Period live, Period next, List<Period> periods, String loginUrl) {
    }

    record Problem(int status, String code, String detail, Map<String, String> errors, Period period) {
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcTemplate jdbc;

    private UserView owner;
    private UserView operator;
    private String token;

    @BeforeEach
    void seed() {
        clear();
        owner = userService.createInitialAdmin(email("look-owner"), PASSWORD, "Owner");
        operator = userService.createUser(owner.id(), email("look-operator"), PASSWORD, "Operator",
                "PLATFORM_OPERATOR");
        token = login(operator.email());
    }

    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM auth_look_period");
        jdbc.update("DELETE FROM app_setting_change WHERE key = 'auth.look.schedule'");
    }

    @Test
    void anonymousReadsDefaultAndDoesNotLearnOfAComingPeriod() {
        create("christmas", inDays(2), inDays(3));

        ResponseEntity<String> response = restTemplate.getForEntity(PUBLIC, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(response.getBody()).isEqualTo("{\"look\":\"default\",\"endsAt\":null}");
    }

    @Test
    void aLookTurnedOnIsReadAnonymouslyWithItsEndOnly() {
        Instant end = inDays(1);
        ResponseEntity<Schedule> saved = create("tet", null, end);

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody().live().look()).isEqualTo("tet");
        assertThat(saved.getBody().live().updatedBy()).isEqualTo(operator.email());
        assertThat(restTemplate.getForEntity(PUBLIC, String.class).getBody())
                .isEqualTo("{\"look\":\"tet\",\"endsAt\":\"" + end + "\"}");
    }

    @Test
    void theAdminPathsNeedATokenAndThePermission() {
        UserView support = userService.createUser(owner.id(), email("look-support"), PASSWORD, "Support",
                "CUSTOMER_SUPPORT");
        String other = login(support.email());
        String body = body("tet", null, inDays(1));

        for (var call : List.of(Map.entry(HttpMethod.GET, ADMIN), Map.entry(HttpMethod.GET, ADMIN + "/history"),
                Map.entry(HttpMethod.POST, ADMIN + "/periods"))) {
            String json = call.getKey() == HttpMethod.POST ? body : null;
            assertThat(exchange(call.getKey(), call.getValue(), null, json, Problem.class).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(exchange(call.getKey(), call.getValue(), other, json, Problem.class).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void refusalsCarryTheirCodes() {
        ResponseEntity<Problem> noEnd = exchange(HttpMethod.POST, ADMIN + "/periods", token, "{\"look\":\"tet\"}",
                Problem.class);
        ResponseEntity<Problem> unknown = exchange(HttpMethod.POST, ADMIN + "/periods/" + UUID.randomUUID() + "/end",
                token, "{\"version\":1}", Problem.class);

        assertThat(noEnd.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(noEnd.getBody().code()).isEqualTo("auth_look_end_required");
        assertThat(noEnd.getBody().errors()).containsOnlyKeys("endsAt");
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aStaleSaveNamesTheOtherAdministratorTheTimeAndTheCurrentValues() {
        Period loaded = create("christmas", null, inDays(1)).getBody().live();
        UserView second = userService.createUser(owner.id(), email("look-second"), PASSWORD, "Second",
                "PLATFORM_OPERATOR");
        exchange(HttpMethod.PUT, ADMIN + "/periods/" + loaded.id(), login(second.email()),
                "{\"endsAt\":\"" + inDays(2) + "\",\"version\":1}", Schedule.class);

        ResponseEntity<Problem> stale = exchange(HttpMethod.DELETE,
                ADMIN + "/periods/" + loaded.id() + "?version=1", token, null, Problem.class);

        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(stale.getBody().code()).isEqualTo("auth_look_stale");
        assertThat(stale.getBody().period().updatedBy()).isEqualTo(second.email());
        assertThat(stale.getBody().period().updatedAt()).isNotNull();
        assertThat(stale.getBody().period().endsAt()).isEqualTo(inDays(2));
    }

    private Instant inDays(int days) {
        return Instant.now().truncatedTo(ChronoUnit.DAYS).plus(Duration.ofDays(days + 1L));
    }

    private static String body(String look, Instant start, Instant end) {
        return "{\"look\":\"" + look + "\",\"startsAt\":" + (start == null ? "null" : "\"" + start + "\"")
                + ",\"endsAt\":\"" + end + "\",\"replaceLive\":false}";
    }

    private ResponseEntity<Schedule> create(String look, Instant start, Instant end) {
        return exchange(HttpMethod.POST, ADMIN + "/periods", token, body(look, start, end), Schedule.class);
    }

    private <T> ResponseEntity<T> exchange(HttpMethod method, String path, String bearer, String json, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (bearer != null) {
            headers.setBearerAuth(bearer);
        }
        if (json != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(json, headers), type);
    }

    private String login(String email) {
        return restTemplate.postForEntity("/api/v1/auth/login", new LoginRequest(email, PASSWORD),
                TokenResponse.class).getBody().accessToken();
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }
}
