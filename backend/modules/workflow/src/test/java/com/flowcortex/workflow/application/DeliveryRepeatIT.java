package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.RerunOf;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.DeliveryLedger.Outcome;
import com.flowcortex.workflow.application.DeliveryLedger.Permit;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * A message that an earlier run sent, or may have sent, against a real Postgres: what a new run of the same steps
 * may do with it. No channel takes part; the ledger alone decides.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.flyway.locations=filesystem:${flowcortex.migrations.dir}",
        "spring.flyway.postgresql.transactional-lock=false",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({RunResumption.class, RunCreation.class, RunViewFactsFactory.class, DeliveryLedger.class,
        DeliveryRepeats.class, DeliveryRepeatIT.Clocks.class})
@Testcontainers
class DeliveryRepeatIT {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    private static final String SLACK = "slack.deliver";
    private static final String CALL = "workflow.call";
    private static final UUID OWNER = UUID.randomUUID();

    @TestConfiguration(proxyBeanMethods = false)
    static class Clocks {

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @MockitoBean
    private CreditAccounts creditAccounts;

    @MockitoBean
    private MediaJobs mediaJobs;

    @MockitoBean
    private StepExecutorRegistry registry;

    @MockitoBean
    private RunUpdates runUpdates;

    @MockitoBean
    private RunStartGuards runStartGuards;

    @MockitoBean
    private ChildRuns childRuns;

    @Autowired
    private RunResumption resumption;

    @Autowired
    private RunCreation creation;

    @Autowired
    private DeliveryLedger ledger;

    @Autowired
    private WorkflowRepository workflows;

    @Autowired
    private WorkflowRunRepository runs;

    @Autowired
    private RunStepRepository steps;

    @Autowired
    private JdbcTemplate db;

    @BeforeEach
    void noStoredFiles() {
        when(mediaJobs.boundRunInputs(any())).thenReturn(List.of());
    }

    /** A run that ended in error, with its steps in order and none of them completed. */
    private UUID failedRun(String... types) {
        Workflow workflow = workflows.saveAndFlush(new Workflow(UUID.randomUUID(), OWNER, "it", false));
        UUID runId = UUID.randomUUID();
        runs.saveAndFlush(new WorkflowRun(runId, workflow.getId(), OWNER, "in", Instant.now()));
        IntStream.range(0, types.length).forEach(index -> steps.saveAndFlush(
                new RunStep(UUID.randomUUID(), runId, (short) (index + 1), types[index], null, null, null)));
        end(runId);
        return runId;
    }

    private void end(UUID runId) {
        db.update("UPDATE workflow_run SET status = 'error', error_message = 'x', finished_at = now() WHERE id = ?",
                runId);
    }

    private void complete(RunStep step) {
        db.update("UPDATE run_step SET status = 'completed', output = '{}', started_at = now(), finished_at = now() "
                + "WHERE id = ?", step.getId());
    }

    private RunStep step(UUID runId, int order) {
        return steps.findByRunIdOrderByStepOrderAsc(runId).get(order - 1);
    }

    private static StepContext attempt(RunStep step, int attempt) {
        return new StepContext(step.getRunId(), step.getId(), step.getStepOrder(), step.getType(), (short) attempt, "hi",
                null, null);
    }

    private Permit begin(RunStep step) {
        return begin(step, 1);
    }

    private Permit begin(RunStep step, int attempt) {
        return ledger.begin(attempt(step, attempt), OWNER, "slack", 0);
    }

    private void delivered(RunStep step, Outcome outcome) {
        assertThat(begin(step)).isEqualTo(Permit.SEND);
        ledger.finish(attempt(step, 1), outcome);
    }

    private void assertAsks(UUID runId, String message) {
        long before = runs.count();
        assertThatThrownBy(() -> resumption.retryRun(OWNER, runId, 1, false, false))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("DELIVERY_REPEAT_UNCONFIRMED");
                    assertThat(e.getDetail().code()).isEqualTo(message);
                });
        assertThat(runs.count()).isEqualTo(before);
    }

    private UUID retried(UUID runId, int from, boolean acknowledgeRepeat) {
        return resumption.retryRun(OWNER, runId, from, false, acknowledgeRepeat).id();
    }

    @Test
    void runningAgainFromAStepThatSentAsksFirstThenSendsAndSaysItIsARepeat() {
        UUID first = failedRun(SLACK, "echo");
        delivered(step(first, 1), Outcome.SENT);

        assertAsks(first, "workflow.deliveryRepeat.sent");

        assertThat(begin(step(retried(first, 1, true), 1))).isEqualTo(Permit.SEND_REPEAT);
    }

    @Test
    void runningAgainAfterAnUnclearSendOrOneThatDiedAsksFirstThenSaysItMayBeARepeat() {
        UUID unclear = failedRun(SLACK);
        delivered(step(unclear, 1), Outcome.UNCLEAR);
        UUID died = failedRun(SLACK);
        assertThat(begin(step(died, 1))).isEqualTo(Permit.SEND);

        for (UUID run : List.of(unclear, died)) {
            assertAsks(run, "workflow.deliveryRepeat.unclear");
            assertThat(begin(step(retried(run, 1, true), 1))).isEqualTo(Permit.SEND_AGAIN);
        }
    }

    @Test
    void aRunThatSentNothingOrWasRefusedOrKeepsItsSentStepIsNotAsked() {
        UUID refused = failedRun(SLACK);
        delivered(step(refused, 1), Outcome.FAILED);
        assertThat(begin(step(retried(refused, 1, false), 1))).isEqualTo(Permit.SEND);

        UUID kept = failedRun(SLACK, SLACK);
        delivered(step(kept, 1), Outcome.SENT);
        complete(step(kept, 1));
        assertThat(begin(step(retried(kept, 2, false), 2))).isEqualTo(Permit.SEND);
    }

    /** The second run stopped before its delivery step, so only the first run's row says what was sent. */
    @Test
    void theOriginIsCarriedThroughARunThatNeverReachedTheStep() {
        UUID first = failedRun("echo", SLACK);
        delivered(step(first, 2), Outcome.SENT);
        UUID second = retried(first, 1, true);
        end(second);

        assertAsks(second, "workflow.deliveryRepeat.sent");
        assertThat(begin(step(retried(second, 1, true), 2))).isEqualTo(Permit.SEND_REPEAT);
    }

    /** Nothing was sent when the new run was created, so nobody confirmed what the first run sent afterwards. */
    @Test
    void whatAnotherRunSentAfterThisOneWasCreatedIsNotRepeatedWithoutAConfirmation() {
        UUID first = failedRun(SLACK);
        RunStep second = step(retried(first, 1, false), 1);
        delivered(step(first, 1), Outcome.SENT);
        assertThat(begin(second)).isEqualTo(Permit.ALREADY_SENT);

        UUID third = failedRun(SLACK);
        RunStep fourth = step(retried(third, 1, false), 1);
        delivered(step(third, 1), Outcome.UNCLEAR);
        assertThat(begin(fourth)).isEqualTo(Permit.UNCLEAR);
        assertThat(begin(fourth, 2)).isEqualTo(Permit.SEND_AGAIN);
    }

    private UUID calledWorkflow() {
        return workflows.saveAndFlush(new Workflow(UUID.randomUUID(), OWNER, "called", false)).getId();
    }

    private RunView callChild(UUID called, RunStep parent, int attempt) {
        return creation.create(RunCreation.NewRun.child(called, OWNER, definition(called, SLACK), "in",
                null, parent.getRunId(), parent.getId(), (short) attempt, (short) 1));
    }

    private static List<WorkflowStep> definition(UUID workflowId, String... types) {
        List<WorkflowStep> definition = new ArrayList<>();
        for (int index = 0; index < types.length; index++) {
            definition.add(new WorkflowStep(UUID.randomUUID(), workflowId, (short) (index + 1), "s" + index,
                    types[index], null, null));
        }
        return definition;
    }

    @Test
    void aMessageSentByACalledWorkflowIsAskedAboutAndSaidToo() {
        UUID called = calledWorkflow();
        UUID first = failedRun(CALL);
        delivered(step(callChild(called, step(first, 1), 1).id(), 1), Outcome.SENT);

        assertAsks(first, "workflow.deliveryRepeat.sent");

        RunStep callAgain = step(retried(first, 1, true), 1);
        RunStep repeated = step(callChild(called, callAgain, 1).id(), 1);
        assertThat(begin(repeated)).isEqualTo(Permit.SEND_REPEAT);
        ledger.finish(attempt(repeated, 1), Outcome.SENT);
        // The confirmation covered what was sent before it, not what this run sent itself.
        assertThat(begin(step(callChild(called, callAgain, 2).id(), 1))).isEqualTo(Permit.ALREADY_SENT);
        // Another workflow sends another message.
        assertThat(begin(step(callChild(calledWorkflow(), callAgain, 3).id(), 1))).isEqualTo(Permit.SEND);
    }

    @Test
    void retryingACallInTheSameRunNeverSendsTwiceSilently() {
        UUID called = calledWorkflow();
        RunStep sentCall = step(failedRun(CALL), 1);
        delivered(step(callChild(called, sentCall, 1).id(), 1), Outcome.SENT);
        assertThat(begin(step(callChild(called, sentCall, 2).id(), 1))).isEqualTo(Permit.ALREADY_SENT);

        RunStep unclearCall = step(failedRun(CALL), 1);
        delivered(step(callChild(called, unclearCall, 1).id(), 1), Outcome.UNCLEAR);
        assertThat(begin(step(callChild(called, unclearCall, 2).id(), 1))).isEqualTo(Permit.SEND_AGAIN);
    }

    /** A batch retry starts a run from the workflow's steps of today, which may have moved since. */
    @Test
    void aRunThatRetriesABatchRowKeepsTheOriginOfItsDeliveryStep() {
        UUID first = failedRun(SLACK);
        delivered(step(first, 1), Outcome.SENT);
        UUID workflowId = runs.findById(first).orElseThrow().getWorkflowId();

        RunView confirmed = creation.create(RunCreation.NewRun.started(UUID.randomUUID(), workflowId, OWNER,
                definition(workflowId, "echo", SLACK), "in", null, null, List.of(), "batch-1")
                .repeating(new RerunOf(first, Instant.now())));
        RunView unconfirmed = creation.create(RunCreation.NewRun.started(UUID.randomUUID(), workflowId, OWNER,
                definition(workflowId, "echo", SLACK), "in", null, null, List.of(), "batch-2")
                .repeating(new RerunOf(first, null)));

        assertThat(begin(step(unconfirmed.id(), 2))).isEqualTo(Permit.ALREADY_SENT);
        assertThat(begin(step(confirmed.id(), 2))).isEqualTo(Permit.SEND_REPEAT);
    }
}
