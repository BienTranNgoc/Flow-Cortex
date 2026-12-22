package com.flowcortex.app.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Default context: {@code flowcortex.community.enabled} is not set, and absent means off. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class CommunitySwitchedOffIT extends AbstractCommunityIT {

    @Test
    void everyRouteAnswers503AndStoresNothing() {
        Person member = privatePerson("off-member");

        assertThat(page(null, member).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(page(member, member).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(call(HttpMethod.PUT, ME, member.token(),
                Map.of("enabled", true, "openToVisitors", true, "bio", "")).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_profile WHERE user_id = ?", Long.class,
                member.id())).isZero();
    }
}
