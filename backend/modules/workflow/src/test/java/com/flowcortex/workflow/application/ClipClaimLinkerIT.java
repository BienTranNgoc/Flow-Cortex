package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The run-started event links a clip run to the claim its start took, in the transaction that saved the run. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.flyway.locations=filesystem:${flowcortex.migrations.dir}",
        "spring.flyway.postgresql.transactional-lock=false",
        "spring.jpa.hibernate.ddl-auto=validate",
        "flowcortex.clip-guard.provider=h3"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({ClipClaimLinker.class, ClipRunClaims.class, ClipClaimLinkerIT.Config.class})
@EnableConfigurationProperties(ClipGuardProperties.class)
@Testcontainers
class ClipClaimLinkerIT {

    @TestConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkflowRepository workflows;

    @Autowired
    private WorkflowRunRepository runs;

    @Autowired
    private RunStepRepository steps;

    private UUID claim(UUID owner, Duration age) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO clip_run_claim (id, owner_id, claimed_at) VALUES (?, ?, ?)", id, owner,
                Timestamp.from(Instant.now().minus(age)));
        return id;
    }

    private UUID startRun(UUID owner, Instant startedAt, String... stepTypes) {
        UUID[] runId = new UUID[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Workflow workflow = workflows.save(new Workflow(UUID.randomUUID(), owner, "it-" + UUID.randomUUID(), false));
            WorkflowRun run = runs.save(new WorkflowRun(UUID.randomUUID(), workflow.getId(), owner, "in",
                    startedAt.truncatedTo(ChronoUnit.MICROS)));
            short order = 1;
            for (String type : stepTypes) {
                steps.save(new RunStep(UUID.randomUUID(), run.getId(), order++, type));
            }
            events.publishEvent(new WorkflowRunStartedEvent(run.getId()));
            runId[0] = run.getId();
        });
        return runId[0];
    }

    private UUID linkedRunOf(UUID claimId) {
        return jdbc.queryForObject("SELECT run_id FROM clip_run_claim WHERE id = ?", UUID.class, claimId);
    }

    @Test
    void aClipRunStartLinksTheMembersClaimToTheNewRun() {
        UUID owner = UUID.randomUUID();
        UUID claim = claim(owner, Duration.ofSeconds(20));

        UUID runId = startRun(owner, Instant.now(), "llm.text", "generate_video");

        assertThat(linkedRunOf(claim)).isEqualTo(runId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_run_claim WHERE owner_id = ?", Integer.class, owner))
                .isOne();
    }

    @Test
    void aTextOnlyRunLeavesTheClaimUnlinked() {
        UUID owner = UUID.randomUUID();
        UUID claim = claim(owner, Duration.ofSeconds(20));

        startRun(owner, Instant.now(), "llm.text");

        assertThat(linkedRunOf(claim)).isNull();
    }

    @Test
    void aStartWithNoClaimCreatesNone() {
        UUID owner = UUID.randomUUID();

        startRun(owner, Instant.now(), "generate_video");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_run_claim WHERE owner_id = ?", Integer.class, owner))
                .isZero();
    }

    @Test
    void anEventForAnOlderRunDoesNotTakeAnotherStartsClaim() {
        UUID owner = UUID.randomUUID();
        UUID claim = claim(owner, Duration.ofSeconds(20));

        startRun(owner, Instant.now().minus(Duration.ofHours(1)), "generate_video");

        assertThat(linkedRunOf(claim)).isNull();
    }

    @Test
    void aRunThatAlreadyHoldsAClaimDoesNotTakeASecond() {
        UUID owner = UUID.randomUUID();
        UUID first = claim(owner, Duration.ofSeconds(30));
        UUID runId = startRun(owner, Instant.now(), "generate_video");
        UUID second = claim(owner, Duration.ofSeconds(10));

        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> events.publishEvent(new WorkflowRunStartedEvent(runId)));

        assertThat(linkedRunOf(first)).isEqualTo(runId);
        assertThat(linkedRunOf(second)).isNull();
    }
}
