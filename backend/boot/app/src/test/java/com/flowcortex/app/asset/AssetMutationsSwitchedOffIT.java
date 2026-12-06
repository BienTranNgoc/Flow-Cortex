package com.flowcortex.app.asset;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Default context: spaces are off, so every write route answers 503 before it reads or writes anything. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class AssetMutationsSwitchedOffIT extends AbstractWorkflowHttpIT {

    @Test
    void writesWhileSpacesOffAre503() {
        String token = loginAs(newUser("assets-write-off"));
        String id = "/api/v1/assets/" + UUID.randomUUID();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);

        assertThat(send(HttpMethod.PATCH, id, headers, Map.of("title", "x"))).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(send(HttpMethod.DELETE, id, headers, null)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(send(HttpMethod.POST, "/api/v1/assets/bulk", headers,
                Map.of("ids", List.of(UUID.randomUUID()), "action", "trash"))).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private HttpStatus send(HttpMethod method, String path, HttpHeaders headers, Object body) {
        return HttpStatus.valueOf(restTemplate.exchange(path, method, new HttpEntity<>(body, headers), String.class)
                .getStatusCode().value());
    }
}
