package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.application.QaQuestionGenerator.QaPrompt;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

class QaQuestionsPreparationTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");
    private static final String VALID_QUESTIONS = "[{\"id\":\"q1\",\"type\":\"text\",\"question\":\"Any notes?\"}]";

    private ReviewTaskRepository reviewTaskRepository;
    private RunStepRepository runStepRepository;
    private WorkflowRunRepository workflowRunRepository;
    private ObjectProvider<QaQuestionGenerator> generators;
    private QaQuestionGenerator generator;
    private QaQuestionsPool pool;
    private RunUpdates runUpdates;
    private QaQuestionsPreparation preparation;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        reviewTaskRepository = mock(ReviewTaskRepository.class);
        runStepRepository = mock(RunStepRepository.class);
        workflowRunRepository = mock(WorkflowRunRepository.class);
        generators = mock(ObjectProvider.class);
        generator = mock(QaQuestionGenerator.class);
        pool = Runnable::run;
        runUpdates = mock(RunUpdates.class);
        preparation = new QaQuestionsPreparation(reviewTaskRepository, runStepRepository, workflowRunRepository,
                generators, pool, runUpdates);
    }

    @Test
    void ignoresMissingTaskOrNonGeneratingState() {
        UUID missingId = UUID.randomUUID();
        when(reviewTaskRepository.findById(missingId)).thenReturn(Optional.empty());
        preparation.on(new QaReviewOpenedEvent(missingId));

        UUID readyId = UUID.randomUUID();
        ReviewTask ready = new ReviewTask(readyId, UUID.randomUUID(), UUID.randomUUID(), "QA_REVIEW", "content",
                NOW, NOW.plusSeconds(60), ReviewTask.QUESTIONS_READY, QaQuestions.STANDARD_MARKER);
        when(reviewTaskRepository.findById(readyId)).thenReturn(Optional.of(ready));
        preparation.on(new QaReviewOpenedEvent(readyId));

        verifyNoInteractions(generators, runUpdates);
    }

    @Test
    void generatesAndStoresValidQuestionsWithTruncatedPrompt() {
        String longText = "a".repeat(QaQuestionsPreparation.MAX_PROMPT_CHARACTERS + 25);
        ReviewTask task = generatingTask(longText);
        RunStep step = new RunStep(task.getRunStepId(), task.getRunId(), (short) 1, HumanSteps.QA_REVIEW, null,
                "{\"instruction\":\"" + longText + "\"}", null);
        WorkflowRun run = new WorkflowRun(task.getRunId(), UUID.randomUUID(), UUID.randomUUID(), longText, NOW);

        when(reviewTaskRepository.findById(task.getId())).thenReturn(Optional.of(task));
        when(generators.getIfAvailable()).thenReturn(generator);
        when(runStepRepository.findById(task.getRunStepId())).thenReturn(Optional.of(step));
        when(workflowRunRepository.findById(task.getRunId())).thenReturn(Optional.of(run));
        when(generator.questionsJson(any())).thenReturn(Optional.of(VALID_QUESTIONS));
        when(reviewTaskRepository.storeQuestionsIfGenerating(task.getId(), VALID_QUESTIONS)).thenReturn(1);

        preparation.on(new QaReviewOpenedEvent(task.getId()));

        ArgumentCaptor<QaPrompt> promptCaptor = ArgumentCaptor.forClass(QaPrompt.class);
        verify(generator).questionsJson(promptCaptor.capture());
        assertThat(promptCaptor.getValue().instruction()).hasSize(QaQuestionsPreparation.MAX_PROMPT_CHARACTERS);
        assertThat(promptCaptor.getValue().runInput()).hasSize(QaQuestionsPreparation.MAX_PROMPT_CHARACTERS);
        assertThat(promptCaptor.getValue().content()).hasSize(QaQuestionsPreparation.MAX_PROMPT_CHARACTERS);
        verify(runUpdates).touched(task.getRunId());
    }

    private static ReviewTask generatingTask(String content) {
        return new ReviewTask(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "QA_REVIEW", content,
                NOW, NOW.plusSeconds(60), ReviewTask.QUESTIONS_GENERATING, null);
    }
}
