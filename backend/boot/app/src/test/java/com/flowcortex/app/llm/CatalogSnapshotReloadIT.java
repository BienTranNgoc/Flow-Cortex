package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolution.Code;
import com.flowcortex.llm.api.ModelResolution.Refused;
import com.flowcortex.llm.api.ModelResolution.Resolved;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import java.util.LinkedHashMap;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * An admin catalog write reaches the in-memory snapshot of the same instance as soon as it commits, with the
 * refresh interval pushed out of the test's reach so only the write's own reload can explain what is read.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"flowcortex.llm.catalog.refresh-interval=PT1H", "flowcortex.llm.gemini.api-key=reload-it-key"})
@AutoConfigureTestRestTemplate
class CatalogSnapshotReloadIT extends AbstractPostgresBootTest {

    private static final String PASSWORD = "correct-password-1";
    private static final String CAPABILITIES = "/api/v1/admin/ai/capabilities";
    private static final String CAPABILITY = "translate";
    private static final String MODEL = "gemini-3.8-flash";

    @Autowired
    private UserService userService;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ModelCatalog catalog;

    private String token;

    @BeforeEach
    void signInWithAnEmptyModelTable() {
        jdbc.update("DELETE FROM model_catalog");
        UserView admin = userService.createInitialAdmin("reload-" + UUID.randomUUID() + "@example.com", PASSWORD,
                "reload");
        ResponseEntity<Map> login = restTemplate.postForEntity("/api/v1/auth/login",
                Map.of("email", admin.email(), "password", PASSWORD), Map.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        token = (String) login.getBody().get("accessToken");
    }

    @AfterEach
    void restoreTheCatalog() {
        jdbc.update("DELETE FROM model_catalog");
        jdbc.update("UPDATE capability_catalog SET enabled = true");
    }

    private ResponseEntity<Map> call(HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private static String modelPath() {
        return CAPABILITIES + "/" + CAPABILITY + "/model?key=" + MODEL;
    }

    private void createModel() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("modelKey", MODEL);
        body.put("providerKey", "gemini");
        body.put("mode", "text");
        assertThat(call(HttpMethod.POST, CAPABILITIES + "/" + CAPABILITY + "/models", body).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
    }

    private static Map<String, Object> replacement(boolean enabled) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("providerKey", "gemini");
        body.put("mode", "text");
        body.put("enabled", enabled);
        return body;
    }

    @Test
    void switchingACapabilityOffReadsOffAtOnce() {
        assertThat(catalog.capabilityState("generate_video")).isEqualTo(CapabilityState.ON);

        ResponseEntity<Map> switched = call(HttpMethod.PUT, CAPABILITIES + "/generate_video/enabled",
                Map.of("enabled", false));

        assertThat(switched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(catalog.capabilityState("generate_video")).isEqualTo(CapabilityState.OFF);
    }

    @Test
    void aCreatedModelResolvesAndADeletedOneIsUnknownAtOnce() {
        createModel();

        ModelResolution created = catalog.resolve(CAPABILITY, MODEL);
        assertThat(call(HttpMethod.DELETE, modelPath(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        ModelResolution deleted = catalog.resolve(CAPABILITY, MODEL);

        assertThat(created).isInstanceOfSatisfying(Resolved.class,
                resolved -> assertThat(resolved.modelKey()).isEqualTo(MODEL));
        assertThat(deleted).isInstanceOfSatisfying(Refused.class,
                refused -> assertThat(refused.code()).isEqualTo(Code.UNKNOWN_MODEL));
    }

    @Test
    void aReplacedModelIsReadAsItIsNowAtOnce() {
        createModel();

        ResponseEntity<Map> replaced = call(HttpMethod.PUT, modelPath(), replacement(false));

        assertThat(replaced.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(catalog.resolve(CAPABILITY, MODEL)).isInstanceOfSatisfying(Refused.class,
                refused -> assertThat(refused.code()).isEqualTo(Code.DISABLED_MODEL));
    }
}
