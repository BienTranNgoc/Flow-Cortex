package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

/** The simulation switched on outside {@code dev}: only the members on the list may pay. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
    "flowcortex.billing.vietqr-simulation.enabled=true",
    "flowcortex.billing.vietqr-simulation.allowed-emails= Topup-Listed@Example.com ,,",
    "flowcortex.billing.ledger.apply.enabled=false"})
@ActiveProfiles(profiles = "test", inheritProfiles = false)
class TopupAllowedEmailsIT extends AbstractTopupIT {

    private static final String FEATURES = "/api/v1/features";

    @Test
    void aListedMemberSeesTopUpsAndPaysAnOrder() {
        Member member = signedIn(userService.createInitialAdmin("topup-listed@example.com", "password123", "Listed"));
        givePlan(member, "basic");

        assertThat(simulatedTopups(member.token())).isTrue();
        String order = open(member, SMALL).get("id").asString();
        assertThat(read(member, order).get("status").asString()).isEqualTo("pending");
        assertThat(simulate(member, order, "exact").get("status").asString()).isEqualTo("succeeded");
        assertThat(openPlanRaw(member, Map.of("planId", "no-such-plan")).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/v1/billing/plan", member.token(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void anUnlistedMemberIsRefusedOnEveryRouteAsSwitchedOff() {
        Member member = member();
        String unknown = UUID.randomUUID().toString();

        assertThat(simulatedTopups(member.token())).isFalse();
        List<ResponseEntity<String>> refused = List.of(
                openRaw(member, Map.of("packageId", SMALL)),
                get(TOPUPS + "/" + unknown, member.token(), String.class),
                simulateRaw(member, unknown, "exact"),
                openPlanRaw(member, Map.of("planId", "basic")),
                get("/api/v1/billing/plan", member.token(), String.class));

        assertThat(refused).allSatisfy(response -> {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody()).contains("This feature is turned off");
        });
        assertThat(orders(member)).isZero();
    }

    @Test
    void aGuestReadsTopUpsOffAndABrokenTokenIsRefused() {
        assertThat(simulatedTopups(null)).isFalse();
        assertThat(get(FEATURES, "not-a-token", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private boolean simulatedTopups(String token) {
        ResponseEntity<String> response = get(FEATURES, token, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return json(response).get("simulatedTopups").asBoolean();
    }
}
