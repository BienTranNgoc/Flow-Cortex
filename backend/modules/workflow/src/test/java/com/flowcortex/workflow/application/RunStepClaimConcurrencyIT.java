package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single-active dispatch: two concurrent attempts to claim the same pending step must leave
 * exactly one winner. Exercises the production bean ({@link RunStepTransactions#claim}, {@code
 * @Transactional(REQUIRES_NEW)}) so the test proves the same code path the orchestrator uses —
 * an atomic {@code UPDATE ... WHERE status = 'pending'} decided by row count, not
 * read-then-check. Simulates "original execution + a redelivered event" racing the same step.
 *
 * <p>Lives in this module's own {@code @DataJpaTest} (package-private access to {@link
 * RunStepTransactions} needs the same package) — {@link com.flowcortex.workflow.TestWorkflowBootApp}
 * supplies the {@code @SpringBootConfiguration}. A real Postgres (no H2) is required to prove
 * genuine cross-connection SQL atomicity, not just single-threaded correctness.
 *
 * <p>{@code @Transactional(NOT_SUPPORTED)} opts out of {@code @DataJpaTest}'s rolled-back test
 * transaction: the seeded step must be really committed before the two worker threads race to
 * claim it, or neither would see it yet.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(RunStepTransactions.class)
class RunStepClaimConcurrencyIT extends AbstractWorkflowDataJpaIT {

    @Autowired
    private RunStepRepository runStepRepository;

    @Autowired
    private RunStepTransactions runStepTransactions;

    @Autowired
    private WorkflowRepository workflowRepository;

    @Autowired
    private WorkflowRunRepository workflowRunRepository;

    @MockitoBean
    private CreditAccounts creditAccounts;

    @MockitoBean
    private RunUpdates runUpdates;

    @MockitoBean
    private ChildRuns childRuns;

    @Test
    void exactlyOneOfTwoConcurrentClaimsSucceeds() throws Exception {
        Workflow workflow = workflowRepository.saveAndFlush(
                new Workflow(UUID.randomUUID(), UUID.randomUUID(), "it-" + UUID.randomUUID(), false));
        WorkflowRun run = workflowRunRepository.saveAndFlush(
                new WorkflowRun(UUID.randomUUID(), workflow.getId(), UUID.randomUUID(), null, Instant.now()));
        RunStep step = runStepRepository
                .saveAndFlush(new RunStep(UUID.randomUUID(), run.getId(), (short) 1, "echo"));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> attempt = () -> {
                ready.countDown();
                go.await();
                return runStepTransactions.claim(step.getRunId(), step.getId(), (short) 1, Instant.now(),
                        Instant.now().plusSeconds(120), null, () -> { }) == RunStepTransactions.ClaimOutcome.DISPATCHED;
            };

            Future<Boolean> first = pool.submit(attempt);
            Future<Boolean> second = pool.submit(attempt);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            boolean firstWon = first.get(10, TimeUnit.SECONDS);
            boolean secondWon = second.get(10, TimeUnit.SECONDS);

            assertThat(firstWon ^ secondWon)
                    .as("exactly one of the two concurrent claims must win the pending -> running transition")
                    .isTrue();

            RunStep reloaded = runStepRepository.findById(step.getId()).orElseThrow();
            assertThat(reloaded.getStatus()).isEqualTo(RunStepStatus.RUNNING);
        } finally {
            pool.shutdownNow();
        }
    }
}
