package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** A run that filters, totals and charts a table through the real engine and rate card. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class TableStepsIT extends AbstractWorkflowHttpIT {

    private static final String SALES = "[{\"Khu\":\"A\",\"Giá\":10,\"SL\":2},{\"Khu\":\"B\",\"Giá\":5,\"SL\":1},"
            + "{\"Khu\":\"A\",\"Giá\":1,\"SL\":3}]";

    record StartedRun(UUID id) {
    }

    @Test
    void aTableIsTotalledThenChartedForItsOwnerOnly() {
        UserView user = newUser("table-steps");
        WorkflowView workflow = newWorkflow(user.id(), false,
                new NewWorkflowStep("Total", "table.compute", null, """
                        {"computed":{"name":"Tổng","expression":"[Giá] * SL"},"groupBy":["Khu"],
                         "aggregates":[{"fn":"sum","column":"Tổng","as":"Doanh thu"}],
                         "sort":[{"column":"Doanh thu","direction":"desc"}]}"""),
                new NewWorkflowStep("Chart", "table.chart", null,
                        "{\"type\":\"bar\",\"label\":\"Khu\",\"values\":[\"Doanh thu\"]}"));
        String token = loginAs(user);

        ResponseEntity<StartedRun> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", SALES), StartedRun.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView run = awaitTerminal(user.id(), started.getBody().id());

        assertThat(run.status()).isEqualTo("completed");
        assertThat(run.steps().get(0).output())
                .isEqualTo("[{\"Khu\":\"A\",\"Doanh thu\":23},{\"Khu\":\"B\",\"Doanh thu\":5}]");
        assertThat(run.steps().get(1).output()).contains("\"rows\":[{\"Khu\":\"A\",\"Doanh thu\":23}");
        assertThat(get("/api/v1/runs/" + run.id(), loginAs(newUser("table-other")), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
