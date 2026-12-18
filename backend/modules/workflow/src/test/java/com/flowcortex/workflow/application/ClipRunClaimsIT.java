package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The daily clip-run allowance against the migrated schema: what the count includes, how a claim is linked to its
 * run, and that concurrent claims of one member cannot pass the limit. Commits for real, so each test uses its own member.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.flyway.locations=filesystem:${flowcortex.migrations.dir}",
        "spring.flyway.postgresql.transactional-lock=false",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ClipRunClaims.class)
@Testcontainers
class ClipRunClaimsIT {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    private static final Instant NOW = Instant.parse("2026-12-18T14:00:00Z");
    private static final Instant DAY_START = Instant.parse("2026-12-17T17:00:00Z");

    @Autowired
    private ClipRunClaims claims;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkflowRepository workflows;

    @Autowired
    private WorkflowRunRepository runs;

    @Autowired
    private RunStepRepository steps;

    private UUID owner;

    @BeforeEach
    void aFreshMember() {
        owner = UUID.randomUUID();
    }

    private UUID claim(Instant at, UUID runId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO clip_run_claim (id, owner_id, claimed_at, run_id) VALUES (?, ?, ?, ?)",
                id, owner, java.sql.Timestamp.from(at), runId);
        return id;
    }

    private UUID run() {
        Workflow workflow = workflows.saveAndFlush(
                new Workflow(UUID.randomUUID(), owner, "it-" + UUID.randomUUID(), false));
        return runs.saveAndFlush(new WorkflowRun(UUID.randomUUID(), workflow.getId(), owner, "in",
                NOW.truncatedTo(ChronoUnit.MICROS))).getId();
    }

    private void step(UUID runId, int order, String type, String status, String errorCode) {
        RunStep step = steps.saveAndFlush(new RunStep(UUID.randomUUID(), runId, (short) order, type));
        jdbc.update("UPDATE run_step SET status = ?, error_code = ? WHERE id = ?", status, errorCode, step.getId());
    }

    private void runStatus(UUID runId, String status) {
        jdbc.update("UPDATE workflow_run SET status = ? WHERE id = ?", status, runId);
    }

    private UUID linkedRun(String runStatus, String clipStatus, String clipErrorCode) {
        UUID runId = run();
        step(runId, 1, "generate_video", clipStatus, clipErrorCode);
        runStatus(runId, runStatus);
        claim(NOW.minus(Duration.ofHours(1)), runId);
        return runId;
    }

    private int counted() {
        return claims.count(owner, DAY_START, NOW);
    }

    @Test
    void aRunThatEndedInErrorOnAProviderFailureIsNotCounted() {
        linkedRun("error", "error", "provider_request_failed");
        assertThat(counted()).isZero();
    }

    @Test
    void aRunThatEndedInErrorOnATimeoutIsNotCounted() {
        linkedRun("error", "error", "provider_timeout");
        assertThat(counted()).isZero();
    }

    @Test
    void aRunThatWasGivenUpForWantOfH3CapacityIsNotCounted() {
        linkedRun("error", "error", "provider_no_capacity");
        assertThat(counted()).isZero();
    }

    @Test
    void aRunThatEndedInErrorOnAMemberFaultIsCounted() {
        linkedRun("error", "error", "input_rejected");
        assertThat(counted()).isOne();
    }

    @Test
    void aCancelledRunIsCounted() {
        linkedRun("cancelled", "skipped", null);
        assertThat(counted()).isOne();
    }

    @Test
    void aRunWhoseClipFailedWhileASiblingWasCancelledIsNotCounted() {
        UUID runId = run();
        step(runId, 1, "generate_video", "skipped", "sibling_failed");
        step(runId, 2, "generate_video", "error", "provider_timeout");
        runStatus(runId, "error");
        claim(NOW.minus(Duration.ofHours(1)), runId);
        assertThat(counted()).isZero();
    }

    @Test
    void aServiceCodeOnAnotherStepTypeDoesNotFreeTheRun() {
        UUID runId = run();
        step(runId, 1, "generate_video", "completed", null);
        step(runId, 2, "render_video", "error", "provider_request_failed");
        runStatus(runId, "error");
        claim(NOW.minus(Duration.ofHours(1)), runId);
        assertThat(counted()).isOne();
    }

    @Test
    void aSoftDeletedRunStillCounts() {
        UUID runId = linkedRun("completed", "completed", null);
        jdbc.update("UPDATE workflow_run SET deleted_at = ? WHERE id = ?", java.sql.Timestamp.from(NOW), runId);
        assertThat(counted()).isOne();
    }

    @Test
    void anUnlinkedClaimCountsForFiveMinutesOnly() {
        claim(NOW.minus(Duration.ofMinutes(4)), null);
        assertThat(counted()).isOne();
        claim(NOW.minus(Duration.ofMinutes(6)), null);
        assertThat(counted()).isOne();
    }

    @Test
    void aClaimFromBeforeTheDayStartIsNotCounted() {
        UUID runId = run();
        step(runId, 1, "generate_video", "completed", null);
        claim(DAY_START.minusSeconds(1), runId);
        assertThat(counted()).isZero();
    }

    @Test
    void anotherMembersClaimsAreNotCounted() {
        claim(NOW.minusSeconds(30), null);
        assertThat(claims.count(UUID.randomUUID(), DAY_START, NOW)).isZero();
    }

    @Test
    void claimIfBelowInsertsUntilTheLimit() {
        for (int i = 0; i < 4; i++) {
            claim(NOW.minus(Duration.ofMinutes(1)), null);
        }
        assertThat(claims.claimIfBelow(owner, 5, DAY_START, NOW)).isTrue();
        assertThat(counted()).isEqualTo(5);
        assertThat(claims.claimIfBelow(owner, 5, DAY_START, NOW)).isFalse();
        assertThat(counted()).isEqualTo(5);
    }

    @Test
    void linkAttachesTheOldestRecentUnlinkedClaimToTheRun() {
        UUID older = claim(NOW.minus(Duration.ofMinutes(3)), null);
        UUID newer = claim(NOW.minus(Duration.ofMinutes(1)), null);
        UUID runId = run();

        assertThat(claims.link(runId, owner, NOW)).isTrue();

        assertThat(linkedRunOf(older)).isEqualTo(runId);
        assertThat(linkedRunOf(newer)).isNull();
    }

    @Test
    void linkSkipsAClaimOlderThanFiveMinutesAndDoesNothingWithoutOne() {
        UUID stale = claim(NOW.minus(Duration.ofMinutes(6)), null);
        UUID runId = run();

        assertThat(claims.link(runId, owner, NOW)).isFalse();
        assertThat(linkedRunOf(stale)).isNull();
    }

    @Test
    void twoConcurrentClaimsAtFourCountedLetExactlyOnePass() throws Exception {
        for (int i = 0; i < 4; i++) {
            claim(NOW.minus(Duration.ofMinutes(1)), null);
        }
        CountDownLatch go = new CountDownLatch(1);
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> attempt(go));
        CompletableFuture<Boolean> second = CompletableFuture.supplyAsync(() -> attempt(go));
        go.countDown();

        long passed = java.util.stream.Stream.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS))
                .filter(Boolean::booleanValue).count();

        assertThat(passed).isOne();
        assertThat(counted()).isEqualTo(5);
    }

    private boolean attempt(CountDownLatch go) {
        try {
            assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return claims.claimIfBelow(owner, 5, DAY_START, NOW);
    }

    private UUID linkedRunOf(UUID claimId) {
        return jdbc.queryForObject("SELECT run_id FROM clip_run_claim WHERE id = ?", UUID.class, claimId);
    }
}
