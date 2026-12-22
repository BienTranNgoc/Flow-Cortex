package com.flowcortex.workflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The {@code workflow_run} entity. */
class WorkflowRunTest {

    @Test
    void constructorStartsInRunningStatusWithNoFinishTimeOrError() {
        Instant startedAt = Instant.now();

        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "the-input",
                startedAt);

        assertThat(run.getStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.getInput()).isEqualTo("the-input");
        assertThat(run.getStartedAt()).isEqualTo(startedAt);
        assertThat(run.getFinishedAt()).isNull();
        assertThat(run.getErrorMessage()).isNull();
    }

    @Test
    void aRunKeepsTheOptionsItWasStartedWithAndARunStartedWithoutThemHasNone() {
        WorkflowRun withOptions = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "clip.mp4", "{\"voice\":\"male\"}", Instant.now());
        WorkflowRun withoutOptions = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in",
                Instant.now());

        assertThat(withOptions.getOptions()).isEqualTo("{\"voice\":\"male\"}");
        assertThat(withoutOptions.getOptions()).isNull();
    }

    @Test
    void markCompletedSetsStatusAndFinishedAt() {
        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in",
                Instant.now());
        Instant finishedAt = Instant.now();

        run.markCompleted(finishedAt);

        assertThat(run.getStatus()).isEqualTo(RunStatus.COMPLETED);
        assertThat(run.getFinishedAt()).isEqualTo(finishedAt);
    }

    @Test
    void markErrorSetsStatusErrorMessageAndFinishedAt() {
        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in",
                Instant.now());
        Instant finishedAt = Instant.now();

        run.markError("boom", finishedAt);

        assertThat(run.getStatus()).isEqualTo(RunStatus.ERROR);
        assertThat(run.getErrorMessage()).isEqualTo("boom");
        assertThat(run.getFinishedAt()).isEqualTo(finishedAt);
    }

    @Test
    void onlyARunningRunCanWaitForApproval() {
        WorkflowRun running = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in",
                Instant.now());
        WorkflowRun finished = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in",
                Instant.now());
        Instant finishedAt = Instant.now();
        finished.markError("boom", finishedAt);

        assertThat(running.markWaitingApproval()).isTrue();
        assertThat(running.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(finished.markWaitingApproval()).isFalse();
        assertThat(finished.getStatus()).isEqualTo(RunStatus.ERROR);
        assertThat(finished.getFinishedAt()).isEqualTo(finishedAt);
    }

    @Test
    void traceIdChildFeedbackReopenAndMetadataMutatorsWork() {
        assertThat(new WorkflowRun().getId()).isNull();

        UUID id = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID parentRun = UUID.randomUUID();
        UUID parentStep = UUID.randomUUID();
        Instant now = Instant.parse("2026-06-01T10:00:00Z");

        WorkflowRun run = WorkflowRun.child(id, wfId, owner, "in", "{}", now,
                parentRun, parentStep, (short) 1, (short) 2);
        assertThat(run.getId()).isEqualTo(id);
        assertThat(run.getWorkflowId()).isEqualTo(wfId);
        assertThat(run.getOwnerId()).isEqualTo(owner);
        assertThat(run.getParentRunId()).isEqualTo(parentRun);
        assertThat(run.getParentStepId()).isEqualTo(parentStep);
        assertThat(run.getParentStepAttempt()).isEqualTo((short) 1);
        assertThat(run.getCallDepth()).isEqualTo((short) 2);
        assertThat(run.getDeletedAt()).isNull();
        assertThat(run.getInsight()).isNull();

        run.ensureTraceId();
        String generated = run.getTraceId();
        assertThat(generated).matches("[0-9a-f]{32}");
        run.ensureTraceId();
        assertThat(run.getTraceId()).isEqualTo(generated);
        assertThatThrownBy(() -> run.withTraceId("0123456789abcdef0123456789abcdef"))
                .isInstanceOf(IllegalStateException.class);

        WorkflowRun fresh = new WorkflowRun(id, wfId, owner, "in", null, now, "req-1")
                .withTraceId("0123456789abcdef0123456789abcdef");
        assertThat(fresh.getTraceId()).isEqualTo("0123456789abcdef0123456789abcdef");

        fresh.rename("My Run");
        fresh.setFavorite(true);
        fresh.giveFeedback("down", "slow", "took long", now.plusSeconds(10));
        assertThat(fresh.getTitle()).isEqualTo("My Run");
        assertThat(fresh.isFavorite()).isTrue();
        assertThat(fresh.getFeedbackVerdict()).isEqualTo("down");
        assertThat(fresh.getFeedbackIssue()).isEqualTo("slow");
        assertThat(fresh.getFeedbackDetail()).isEqualTo("took long");
        assertThat(fresh.getFeedbackAt()).isEqualTo(now.plusSeconds(10));

        assertThat(fresh.reopenWaitingApproval()).isFalse();
        assertThat(fresh.markWaitingApproval()).isTrue();
        assertThat(fresh.markError("failed while waiting", now.plusSeconds(20))).isTrue();
        assertThat(fresh.markError("ignored", now.plusSeconds(30))).isFalse();
        assertThat(fresh.reopenWaitingApproval()).isTrue();
        assertThat(fresh.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(fresh.getErrorMessage()).isNull();
        assertThat(fresh.getFinishedAt()).isNull();

        fresh.resume();
        assertThat(fresh.getStatus()).isEqualTo(RunStatus.RUNNING);
    }
}
