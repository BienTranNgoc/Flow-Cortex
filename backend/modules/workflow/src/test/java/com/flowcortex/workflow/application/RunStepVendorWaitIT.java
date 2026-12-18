package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.media.api.VendorWait;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The step's stored vendor wait state against a real Postgres: written for the current attempt and
 * delivery of a running step only, signalled to the run page only when it changes, cleared by a pickup.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.flyway.locations=filesystem:${flowcortex.migrations.dir}",
        "spring.flyway.postgresql.transactional-lock=false",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(RunStepTransactions.class)
@Testcontainers
class RunStepVendorWaitIT {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final VendorWait COLD_START = new VendorWait(VendorWait.Phase.STARTING_MACHINE, null, 420, 660);

    @MockitoBean
    private CreditAccounts creditAccounts;

    @MockitoBean
    private RunUpdates runUpdates;

    @MockitoBean
    private ChildRuns childRuns;

    @Autowired
    private RunStepRepository runStepRepository;

    @Autowired
    private WorkflowRunRepository workflowRunRepository;

    @Autowired
    private WorkflowRepository workflowRepository;

    @Autowired
    private RunStepTransactions transactions;

    private RunStep claimed() {
        Workflow workflow = workflowRepository.saveAndFlush(
                new Workflow(UUID.randomUUID(), UUID.randomUUID(), "it-" + UUID.randomUUID(), false));
        WorkflowRun run = workflowRunRepository.saveAndFlush(
                new WorkflowRun(UUID.randomUUID(), workflow.getId(), UUID.randomUUID(), "in", NOW));
        RunStep step = runStepRepository.saveAndFlush(new RunStep(UUID.randomUUID(), run.getId(), (short) 1, "probe"));
        transactions.claim(step.getRunId(), step.getId(), (short) 1, NOW, NOW.plusSeconds(1800), "in", () -> { });
        clearInvocations(runUpdates);
        return step;
    }

    private RunStep reload(RunStep step) {
        return runStepRepository.findById(step.getId()).orElseThrow();
    }

    private boolean record(RunStep step, int attempt, int deliveryCount, VendorWait wait) {
        return transactions.recordVendorWait(step.getRunId(), step.getId(), (short) attempt, (short) deliveryCount,
                wait, NOW.plusSeconds(5));
    }

    @Test
    void theFirstWaitStateIsStoredAndSignalledOnce() {
        RunStep step = claimed();

        assertThat(record(step, 1, 0, COLD_START)).isTrue();

        RunStep stored = reload(step);
        assertThat(stored.getVendorWaitPhase()).isEqualTo("starting_machine");
        assertThat(stored.getVendorWaitQueuePosition()).isNull();
        assertThat(stored.getVendorWaitEtaMinSeconds()).isEqualTo(420);
        assertThat(stored.getVendorWaitEtaMaxSeconds()).isEqualTo(660);
        assertThat(stored.getVendorWaitReportedAt()).isEqualTo(NOW.plusSeconds(5));
        verify(runUpdates, times(1)).touched(stored.getRunId());
    }

    @Test
    void anIdenticalSecondReportChangesNothingAndSignalsNothing() {
        RunStep step = claimed();
        record(step, 1, 0, COLD_START);
        clearInvocations(runUpdates);

        assertThat(transactions.recordVendorWait(step.getRunId(), step.getId(), (short) 1, (short) 0, COLD_START,
                NOW.plusSeconds(35))).isFalse();

        assertThat(reload(step).getVendorWaitReportedAt()).isEqualTo(NOW.plusSeconds(5));
        verify(runUpdates, never()).touched(any());
    }

    @Test
    void aChangedReportOfEitherNumberOrThePhaseIsStoredAndSignalled() {
        RunStep step = claimed();
        record(step, 1, 0, new VendorWait(VendorWait.Phase.IN_QUEUE, 2, null, null));

        assertThat(record(step, 1, 0, new VendorWait(VendorWait.Phase.IN_QUEUE, 1, null, null))).isTrue();
        assertThat(record(step, 1, 0, new VendorWait(VendorWait.Phase.IN_QUEUE, null, null, null))).isTrue();
        assertThat(record(step, 1, 0, new VendorWait(VendorWait.Phase.RENDERING, null, 0, 0))).isTrue();

        RunStep stored = reload(step);
        assertThat(stored.getVendorWaitPhase()).isEqualTo("rendering");
        assertThat(stored.getVendorWaitQueuePosition()).isNull();
        assertThat(stored.getVendorWaitEtaMaxSeconds()).isZero();
        verify(runUpdates, times(4)).touched(stored.getRunId());
    }

    @Test
    void aReportForAnOldAttemptOrAnOlderDeliveryIsIgnored() {
        RunStep step = claimed();
        transactions.recordPickup(step.getRunId(), step.getId(), (short) 1, NOW, NOW.plusSeconds(120),
                NOW.plusSeconds(300), (short) 2);
        clearInvocations(runUpdates);

        assertThat(record(step, 2, 2, COLD_START)).isFalse();
        assertThat(record(step, 1, 1, COLD_START)).isFalse();

        assertThat(reload(step).getVendorWaitPhase()).isNull();
        verify(runUpdates, never()).touched(any());
    }

    @Test
    void aClosedStepIgnoresTheReport() {
        RunStep step = claimed();
        transactions.complete(step.getRunId(), step.getId(), (short) 1, "out", null, NOW);

        assertThat(record(step, 1, 0, COLD_START)).isFalse();

        assertThat(reload(step).getVendorWaitPhase()).isNull();
    }

    @Test
    void aPickupClearsTheStoredWaitState() {
        RunStep step = claimed();
        record(step, 1, 0, COLD_START);

        assertThat(transactions.recordPickup(step.getRunId(), step.getId(), (short) 1, NOW.plusSeconds(60),
                NOW.plusSeconds(180), NOW.plusSeconds(400), (short) 1)).isTrue();

        RunStep cleared = reload(step);
        assertThat(cleared.getVendorWaitPhase()).isNull();
        assertThat(cleared.getVendorWaitQueuePosition()).isNull();
        assertThat(cleared.getVendorWaitEtaMinSeconds()).isNull();
        assertThat(cleared.getVendorWaitEtaMaxSeconds()).isNull();
        assertThat(cleared.getVendorWaitReportedAt()).isNull();
    }
}
