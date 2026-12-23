package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.domain.WorkflowVersion;
import com.flowcortex.workflow.domain.WorkflowVersionSource;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowVersionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** A version released while a start is being checked: the answers and the steps still belong to one version. */
class StartFromOneVersionTest {

    private final UUID member = UUID.randomUUID();
    private final Workflow workflow = new Workflow(UUID.randomUUID(), UUID.randomUUID(), "Form", true);
    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final WorkflowVersionRepository versions = mock(WorkflowVersionRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final RunCreation creation = mock(RunCreation.class);
    private final RunStartGuards guards = new RunStartGuards(List.of());
    private final StepExecutorRegistry registry = new StepExecutorRegistry(mediaJobs, Clock.systemUTC());
    private final ServedDefinitions served = new ServedDefinitions(mock(WorkflowStepRepository.class), versions);

    @BeforeEach
    void theFormIsRenamedAfterTheFirstRead() {
        when(workflows.findVisibleTo(workflow.getId(), member)).thenReturn(Optional.of(workflow));
        when(versions.findPinnedBy(any(), any()))
                .thenReturn(List.of(version(1, "topic")), List.of(version(2, "title")));
    }

    private WorkflowVersion version(int number, String key) {
        Workflow definition = new Workflow(workflow.getId(), workflow.getOwnerId(), "Form", true);
        definition.setInputForm(InputForm.write(List.of(new InputField(key, key, null, InputField.SHORT_TEXT, false,
                null, null, null, null, null))));
        WorkflowStep step = new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "s", "echo",
                "{input:" + key + "}");
        return new WorkflowVersion(UUID.randomUUID(), workflow.getId(), number, null, WorkflowVersionSource.PUBLISH,
                null, WorkflowSnapshots.of(definition, List.of(step)).toString(), workflow.getOwnerId(), Instant.now());
    }

    private RunCreation.NewRun created() {
        ArgumentCaptor<RunCreation.NewRun> run = ArgumentCaptor.forClass(RunCreation.NewRun.class);
        verify(creation).create(run.capture());
        return run.getValue();
    }

    private void assertOneVersion() {
        RunCreation.NewRun run = created();
        assertThat(run.steps()).extracting(WorkflowStep::getInputRef).containsExactly("{input:topic}");
        assertThat(run.inputValues()).isEqualTo("{\"topic\":\"Tea\"}");
    }

    @Test
    void aRunStart() {
        WorkflowRunServiceImpl service = new WorkflowRunServiceImpl(workflows, served, runs,
                mock(RunStepRepository.class), registry, mediaJobs, mock(UserDirectory.class), guards, creation,
                mock(CreditAccounts.class), RunViewFactsFactories.insightOff(), true);

        service.startRun(member, workflow.getId(), Map.of("topic", "Tea"), null, false, null);

        assertOneVersion();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCallFromAnotherWorkflow() {
        UUID parentRun = UUID.randomUUID();
        when(runs.findById(parentRun)).thenReturn(Optional.of(
                new WorkflowRun(parentRun, UUID.randomUUID(), member, "in", null, Instant.now())));
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ObjectProvider<RunStartGuards> guardsProvider = mock(ObjectProvider.class);
        when(guardsProvider.getObject()).thenReturn(guards);
        ObjectProvider<StepExecutorRegistry> registryProvider = mock(ObjectProvider.class);
        when(registryProvider.getObject()).thenReturn(registry);

        new WorkflowCallStepExecutor(runs, workflows, served, guardsProvider, registryProvider, mediaJobs, creation,
                new TransactionTemplate(transactions), true, Duration.ofHours(1)).execute(new StepContext(parentRun,
                        UUID.randomUUID(), 1, WorkflowCallStepExecutor.TYPE, (short) 1, "{\"topic\":\"Tea\"}",
                        "{\"workflowId\":\"" + workflow.getId() + "\"}", null, RunOptions.DEFAULTS,
                        new ArrayList<>()));

        assertOneVersion();
    }
}
