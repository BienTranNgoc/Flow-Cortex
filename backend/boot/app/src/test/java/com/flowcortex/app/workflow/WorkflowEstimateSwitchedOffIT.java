package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The estimate route at the credits default (off): a dedicated context, since the switch binds at startup. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "flowcortex.workflow.reaper-interval-ms=3600000")
@AutoConfigureTestRestTemplate
class WorkflowEstimateSwitchedOffIT extends AbstractWorkflowHttpIT {

    record ProblemView(int status, String detail) {
    }

    @Test
    void theEstimateIsRefusedWith503() {
        UserView owner = newUser("estimate-credits-off");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null));

        ResponseEntity<ProblemView> response = get("/api/v1/workflows/" + workflow.id() + "/estimate",
                loginAs(owner), ProblemView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().detail()).isEqualTo("This feature is turned off");
    }
}
