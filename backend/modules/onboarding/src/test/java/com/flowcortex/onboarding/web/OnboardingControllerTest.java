package com.flowcortex.onboarding.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.application.OnboardingSampleService.SampleWorkflow;
import com.flowcortex.onboarding.application.OnboardingService;
import com.flowcortex.onboarding.application.OnboardingService.Builder;
import com.flowcortex.onboarding.application.OnboardingService.ProgressSaved;
import com.flowcortex.onboarding.application.OnboardingService.QuizSaved;
import com.flowcortex.onboarding.application.OnboardingService.Result;
import com.flowcortex.onboarding.application.OnboardingService.Status;
import com.flowcortex.onboarding.domain.FirstResultState;
import com.flowcortex.onboarding.domain.Recommendation;
import com.flowcortex.onboarding.domain.StoredAnswers;
import com.flowcortex.onboarding.infrastructure.OnboardingRecord;
import com.flowcortex.onboarding.web.OnboardingChoices.ContentType;
import com.flowcortex.onboarding.web.OnboardingChoices.Industry;
import com.flowcortex.onboarding.web.OnboardingChoices.Purpose;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class OnboardingControllerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private final UUID userId = UUID.randomUUID();
    private OnboardingService onboarding;
    private UserDirectory userDirectory;
    private OnboardingController controller;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        onboarding = mock(OnboardingService.class);
        userDirectory = mock(UserDirectory.class);
        controller = new OnboardingController(onboarding, userDirectory);
        jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(userId.toString());
        CurrentUser user = new CurrentUser(userId, userId, "member@flowcortex.dev", "Member", "MEMBER", "ACTIVE",
                true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
    }

    @Test
    void statusMapsPopulatedAnswersProgressAndSampleWorkflow() {
        UUID workflowId = UUID.randomUUID();
        StoredAnswers answers = new StoredAnswers(
                List.of("marketing_content", "automation", "documents_reports", "customer_care", "research", "other"),
                "google", "builder",
                List.of("marketing", "sales", "finance", "hr", "tech", "other"),
                List.of("text", "image", "audio", "video", "spreadsheet", "document", "slide"),
                "team");
        ObjectNode progress = (ObjectNode) JSON.readTree(
                "{\"v\":2,\"step\":\"quiz\",\"question\":3,\"surveyDeferredAt\":\"2026-11-10T08:00:00Z\","
                        + "\"finishedAt\":\"2026-11-10T09:00:00Z\",\"updatedAt\":\"2026-11-10T09:00:00Z\"}");
        OnboardingRecord record = new OnboardingRecord(answers, NOW, progress, JSON.createObjectNode(), null);
        Status status = new Status(record, true, false, null, new SampleWorkflow(workflowId, "Demo", "Hello"),
                FirstResultState.REPORTED);
        when(onboarding.status(eq(userId), any(Locale.class))).thenReturn(status);

        OnboardingStatusResponse response = controller.status(jwt);

        assertThat(response.completed()).isTrue();
        assertThat(response.completedAt()).isEqualTo(NOW);
        assertThat(response.purposes()).containsExactly(Purpose.values());
        assertThat(response.industries()).containsExactly(Industry.values());
        assertThat(response.contentTypes()).containsExactly(ContentType.values());
        assertThat(response.source()).isEqualTo("google");
        assertThat(response.aiLevel()).isEqualTo("builder");
        assertThat(response.usageType()).isEqualTo("team");
        assertThat(response.progress().v()).isEqualTo(2);
        assertThat(response.progress().step()).isEqualTo("quiz");
        assertThat(response.progress().question()).isEqualTo(3);
        assertThat(response.progress().surveyDeferredAt()).isEqualTo("2026-11-10T08:00:00Z");
        assertThat(response.progress().finishedAt()).isEqualTo("2026-11-10T09:00:00Z");
        assertThat(response.progress().updatedAt()).isEqualTo("2026-11-10T09:00:00Z");
        assertThat(response.sampleWorkflow().id()).isEqualTo(workflowId);
        assertThat(response.sampleWorkflow().name()).isEqualTo("Demo");
        assertThat(response.sampleWorkflow().input()).isEqualTo("Hello");
        assertThat(response.firstResult()).isEqualTo("reported");
    }

    @Test
    void statusHandlesEmptyAnswersNullSampleAndWrongTypedProgressFields() {
        ObjectNode malformedProgress = (ObjectNode) JSON.readTree("{\"v\":\"two\",\"step\":42}");
        OnboardingRecord record = new OnboardingRecord(StoredAnswers.empty(), null, malformedProgress,
                JSON.createObjectNode(), null);
        Status status = new Status(record, false, true, "first", null, FirstResultState.NONE);
        when(onboarding.status(eq(userId), any(Locale.class))).thenReturn(status);

        OnboardingStatusResponse response = controller.status(jwt);

        assertThat(response.completed()).isFalse();
        assertThat(response.purposes()).isNull();
        assertThat(response.industries()).isNull();
        assertThat(response.contentTypes()).isNull();
        assertThat(response.sampleWorkflow()).isNull();
        assertThat(response.progress().v()).isNull();
        assertThat(response.progress().step()).isNull();
        assertThat(response.progress().question()).isNull();
        assertThat(response.entry()).isEqualTo("first");
        assertThat(response.firstResult()).isEqualTo("none");
    }

    @Test
    void saveQuizAndPatchQuizMapSkippedFlagCorrectly() {
        JsonNode body = JSON.readTree("{}");
        when(onboarding.submitQuiz(userId, body))
                .thenReturn(new QuizSaved(true, NOW, false), new QuizSaved(true, NOW, true));

        QuizSaveResponse saved = controller.saveQuiz(jwt, body);
        assertThat(saved.completed()).isTrue();
        assertThat(saved.completedAt()).isEqualTo(NOW);
        assertThat(saved.skipped()).isNull();

        QuizSaveResponse patched = controller.patchQuiz(jwt, body);
        assertThat(patched.skipped()).isTrue();
    }

    @Test
    void saveProgressResultResetAndBuilderRoutesDelegateToService() {
        JsonNode body = JSON.readTree("{}");
        ObjectNode progress = (ObjectNode) JSON.readTree("{\"v\":2,\"step\":\"welcome\"}");
        when(onboarding.saveProgress(userId, body)).thenReturn(new ProgressSaved(progress, NOW));
        ProgressResponse progressResponse = controller.saveProgress(jwt, body);
        assertThat(progressResponse.progress().step()).isEqualTo("welcome");
        assertThat(progressResponse.completedAt()).isEqualTo(NOW);

        when(onboarding.result(userId)).thenReturn(new Result(true, new Recommendation("tech", "tech", "team"), "tried"));
        OnboardingResultResponse resultResponse = controller.result(jwt);
        assertThat(resultResponse.completed()).isTrue();
        assertThat(resultResponse.industry()).isEqualTo("tech");
        assertThat(resultResponse.track()).isEqualTo("tech");
        assertThat(resultResponse.aiLevel()).isEqualTo("tried");
        assertThat(resultResponse.usageType()).isEqualTo("team");

        OnboardingResetResponse resetResponse = controller.reset(jwt);
        assertThat(resetResponse.completed()).isFalse();
        verify(onboarding).reset(userId);

        ObjectNode builderState = JSON.createObjectNode().put("step", 2);
        when(onboarding.saveBuilderProgress(userId, body)).thenReturn(new Builder(builderState, null));
        BuilderOnboardingResponse savedBuilder = controller.saveBuilderProgress(jwt, body);
        assertThat(savedBuilder.state()).containsEntry("step", 2);
        assertThat(savedBuilder.completedAt()).isNull();

        when(onboarding.completeBuilder(userId, body)).thenReturn(new Builder(builderState, NOW));
        BuilderOnboardingResponse completedBuilder = controller.completeBuilder(jwt, body);
        assertThat(completedBuilder.completedAt()).isEqualTo(NOW);
    }

    @Test
    void throwsNotFoundWhenCallerIsMissingFromUserDirectory() {
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.reset(jwt)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void contractBodyRecordsExposeTheirFields() {
        OnboardingQuizBody quizBody = new OnboardingQuizBody(List.of(Purpose.OTHER), "other", "beginner",
                List.of(Industry.OTHER), List.of(ContentType.TEXT), "personal", true, false);
        assertThat(quizBody.purposes()).containsExactly(Purpose.OTHER);
        assertThat(quizBody.source()).isEqualTo("other");
        assertThat(quizBody.aiLevel()).isEqualTo("beginner");
        assertThat(quizBody.industries()).containsExactly(Industry.OTHER);
        assertThat(quizBody.contentTypes()).containsExactly(ContentType.TEXT);
        assertThat(quizBody.usageType()).isEqualTo("personal");
        assertThat(quizBody.finished()).isTrue();
        assertThat(quizBody.skipped()).isFalse();

        OnboardingProgressBody progressBody = new OnboardingProgressBody("quiz", 1, false, true);
        assertThat(progressBody.step()).isEqualTo("quiz");
        assertThat(progressBody.question()).isEqualTo(1);
        assertThat(progressBody.surveyDeferred()).isFalse();
        assertThat(progressBody.finished()).isTrue();

        BuilderProgressBody builderProgressBody = new BuilderProgressBody(Map.of("step", 1));
        assertThat(builderProgressBody.state()).containsEntry("step", 1);

        BuilderCompleteBody builderCompleteBody = new BuilderCompleteBody("finished");
        assertThat(builderCompleteBody.reason()).isEqualTo("finished");
    }
}
