package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The step-types route at the credits default (off): a dedicated context, since the switch binds at startup. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "flowcortex.workflow.reaper-interval-ms=3600000")
@AutoConfigureTestRestTemplate
class StepTypesSwitchedOffIT extends AbstractWorkflowHttpIT {

    @Test
    void everyEntryIsServedWithNullPrices() {
        ResponseEntity<Map[]> response = get("/api/v1/step-types", loginAs(newUser("step-types-credits-off")),
                Map[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(Arrays.asList(response.getBody())).isNotEmpty().allSatisfy(entry -> assertThat(entry)
                .containsKey("prices").containsEntry("prices", null));
    }
}
