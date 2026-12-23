package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.dub;
import static com.flowcortex.workflow.application.DubFixtures.slots;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.application.VirtualAudience.Line;
import com.flowcortex.workflow.application.VirtualAudience.Viewer;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.server.ResponseStatusException;

/** What the AI is asked about a waiting dub review, and every reason not to ask it. */
@ExtendWith(OutputCaptureExtension.class)
class VirtualAudienceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static final List<Line> LINES = List.of(new Line(3, "Cả nhà ơi, xem này"), new Line(7, " \u00a0"),
            new Line(8, "Nấu rất nhanh"));

    private final ReviewTaskRepository reviewTasks = mock(ReviewTaskRepository.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final LlmSlots llm = slots();
    private final WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), OWNER, "clip.mp4", NOW);

    private static String segments(int... indexes) {
        return Arrays.stream(indexes).mapToObj(index -> "{\"index\":" + index + ",\"startMs\":" + index * 1500
                        + ",\"endMs\":" + (index + 1) * 1500 + ",\"zh\":\"家人们\",\"vi\":\"Bản nháp\"}")
                .collect(Collectors.joining(",", "{\"segments\":[", "]}"));
    }

    private ReviewTask waitingTask(String payload) {
        ReviewTask task = new ReviewTask(UUID.randomUUID(), run.getId(), UUID.randomUUID(), "APPROVAL_CHECKPOINT",
                payload, NOW, NOW.plus(Duration.ofDays(7)), null);
        run.markWaitingApproval();
        when(reviewTasks.findById(task.getId())).thenReturn(Optional.of(task));
        when(runs.findByIdAndOwnerId(run.getId(), OWNER)).thenReturn(Optional.of(run));
        return task;
    }

    private List<VirtualAudience.Reaction> simulate(DubProperties dub, ReviewTask task, List<Line> lines) {
        return new VirtualAudience(reviewTasks, runs, llm, dub).simulate(OWNER, task.getId(), lines);
    }

    private ResponseStatusException refusal(DubProperties dub, ReviewTask task, List<Line> lines) {
        return catchThrowableOfType(ResponseStatusException.class, () -> simulate(dub, task, lines));
    }

    private String unprocessableCode(ReviewTask task, List<Line> lines) {
        return catchThrowableOfType(UnprocessableEntityException.class, () -> simulate(dub(), task, lines)).getCode();
    }

    private static LlmJsonResult answered(String json) {
        return new LlmJsonResult.Answered(json, "gemini-3.5-flash-lite", 10, 10);
    }

    private static LlmJsonResult answer(int leavesAt, String reason) {
        return answered(Arrays.stream(Viewer.values()).map(viewer -> "{\"viewer\":\"" + viewer.key()
                        + "\",\"stays\":false,\"index\":" + leavesAt + ",\"reason\":\"" + reason + "\"}")
                .collect(Collectors.joining(",", "[", "]")));
    }

    private LlmJsonResult ask() {
        return llm.generateJson(any(LlmSlotRequest.class));
    }

    private void verifyNothingAsked() {
        verify(llm, never()).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void theLinesInTheBoxesAreSentAsDataWithTheTasksTimesAndWithoutTheEmptyOne() {
        when(ask()).thenReturn(answer(8, "Hơi lan man"));

        assertThat(simulate(dub(), waitingTask(segments(3, 7, 8)), LINES)).hasSize(5)
                .allSatisfy(reaction -> assertThat(reaction.leavesAt()).isEqualTo(8));

        ArgumentCaptor<LlmSlotRequest> request = ArgumentCaptor.forClass(LlmSlotRequest.class);
        verify(llm).generateJson(request.capture());
        assertThat(request.getValue().slot()).isEqualTo("dub-audience");
        assertThat(request.getValue().deadline()).isEqualTo(Duration.ofSeconds(140));
        assertThat(request.getValue().userText())
                .endsWith("\nLines: [{\"index\":3,\"start\":4.5,\"end\":6.0,\"text\":\"Cả nhà ơi, xem này\"},"
                        + "{\"index\":8,\"start\":12.0,\"end\":13.5,\"text\":\"Nấu rất nhanh\"}]")
                .doesNotContain("家人们").doesNotContain("Bản nháp");
        for (Viewer viewer : Viewer.values()) {
            assertThat(request.getValue().userText()).contains("\"viewer\":\"" + viewer.key() + "\"");
            assertThat(request.getValue().responseSchemaJson()).contains("\"" + viewer.key() + "\"");
        }
    }

    @Test
    void anUnknownOrForeignTaskIsNotFound() {
        ReviewTask task = waitingTask(segments(3, 7, 8));
        VirtualAudience audience = new VirtualAudience(reviewTasks, runs, llm, dub());

        assertThatThrownBy(() -> audience.simulate(OWNER, UUID.randomUUID(), LINES))
                .isInstanceOfSatisfying(NotFoundException.class,
                        e -> assertThat(e.getDetail().code()).isEqualTo("reviewTask.decision.notFound"));
        assertThatThrownBy(() -> audience.simulate(UUID.randomUUID(), task.getId(), LINES))
                .isInstanceOfSatisfying(NotFoundException.class,
                        e -> assertThat(e.getDetail().code()).isEqualTo("reviewTask.decision.notFound"));
        verifyNothingAsked();
    }

    @Test
    void aDecidedTaskAStoppedRunAndAnotherKindOfReviewAreConflicts() {
        ReviewTask decided = waitingTask(segments(3, 7, 8));
        decided.reject(OWNER, NOW);
        ReviewTask script = waitingTask("a script");

        assertThatThrownBy(() -> simulate(dub(), decided, LINES)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> simulate(dub(), script, LINES)).isInstanceOf(ConflictException.class);

        ReviewTask stopped = waitingTask(segments(3, 7, 8));
        run.markError("stopped", NOW);
        assertThatThrownBy(() -> simulate(dub(), stopped, LINES)).isInstanceOf(ConflictException.class);
        verifyNothingAsked();
    }

    @Test
    void linesThatAreNotTheTasksAreABadRequest() {
        ReviewTask task = waitingTask(segments(3, 7, 8));

        for (List<Line> lines : List.of(LINES.subList(0, 2), LINES.reversed(),
                List.of(new Line(1, "a"), new Line(2, "b"), new Line(3, "c")),
                Collections.<Line>nCopies(3, null))) {
            assertThat(refusal(dub(), task, lines).getStatusCode().value()).isEqualTo(400);
        }
        verifyNothingAsked();
    }

    @Test
    void anEmptyOrTooLongScriptIsRefusedBeforeTheAiIsAsked() {
        ReviewTask task = waitingTask(segments(3, 7, 8));
        List<Line> empty = List.of(new Line(3, ""), new Line(7, "  "), new Line(8, "\n"));
        List<Line> long20001 = List.of(new Line(3, "ấ".repeat(20_000)), new Line(7, ""), new Line(8, "a"));
        assertThat(unprocessableCode(task, empty)).isEqualTo("NOTHING_TO_READ");
        assertThat(unprocessableCode(task, long20001)).isEqualTo("SCRIPT_TOO_LONG");

        int[] indexes = IntStream.rangeClosed(1, 301).toArray();
        List<Line> lines = Arrays.stream(indexes).mapToObj(index -> new Line(index, "Câu")).toList();
        assertThat(unprocessableCode(waitingTask(segments(indexes)), lines)).isEqualTo("SCRIPT_TOO_LONG");
        verifyNothingAsked();
    }

    @Test
    void twentyThousandCharactersAreStillRead() {
        when(ask()).thenReturn(answer(3, "Hơi lan man"));
        List<Line> lines = List.of(new Line(3, "ấ".repeat(20_000)), new Line(7, ""), new Line(8, ""));

        assertThat(simulate(dub(), waitingTask(segments(3, 7, 8)), lines)).hasSize(5);
    }

    @Test
    void threeHundredLinesAreStillRead() {
        when(ask()).thenReturn(answer(300, "Hơi lan man"));
        int[] indexes = IntStream.rangeClosed(1, 300).toArray();
        List<Line> lines = Arrays.stream(indexes).mapToObj(index -> new Line(index, "Câu")).toList();

        assertThat(simulate(dub(), waitingTask(segments(indexes)), lines)).hasSize(5);
    }

    @Test
    void withDubbingOffTheAiIsNotAsked() {
        ResponseStatusException refused = refusal(dub(false, 13), waitingTask(segments(3, 7, 8)), LINES);

        assertThat(refused.getStatusCode().value()).isEqualTo(503);
        assertThat(refused.getBody().getProperties()).containsEntry("code", "dub_disabled");
        verifyNothingAsked();
    }

    @Test
    void failuresKeepTheirCodesAndNeitherLogsNorMessagesCarryText(CapturedOutput output) {
        when(ask()).thenReturn(new LlmJsonResult.Failed(LlmJsonResult.Kind.QUOTA_EXCEEDED),
                new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT),
                new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM),
                new LlmJsonResult.Failed(LlmJsonResult.Kind.UNUSABLE),
                new LlmJsonResult.Blocked("SAFETY"),
                answer(7, "Hơi lan man"),
                answered("Hơi lan man"));
        ReviewTask task = waitingTask(segments(3, 7, 8));

        for (String code : List.of("provider_quota_exceeded", "provider_unavailable", "provider_unavailable",
                "answer_unusable", "answer_unusable", "answer_unusable", "answer_unusable")) {
            ResponseStatusException refused = refusal(dub(), task, LINES);
            assertThat(refused.getStatusCode().value()).isEqualTo("answer_unusable".equals(code) ? 502 : 503);
            assertThat(refused.getBody().getProperties()).containsEntry("code", code);
            assertThat(refused.getMessage()).doesNotContain("lan man").doesNotContain("nhà");
            assertThat(output).contains("outcome=" + code);
        }
        assertThat(output).doesNotContain("lan man").doesNotContain("nhà").doesNotContain("nhanh");
    }
}
