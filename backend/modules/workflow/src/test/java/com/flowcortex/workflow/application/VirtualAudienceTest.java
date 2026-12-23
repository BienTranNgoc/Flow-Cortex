package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.KEY;
import static com.flowcortex.workflow.application.DubFixtures.dub;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.application.VirtualAudience.Line;
import com.flowcortex.workflow.application.VirtualAudience.Viewer;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.application.provider.GeminiClient;
import com.flowcortex.workflow.application.provider.GeminiException;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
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
    private final GeminiClient gemini = mock(GeminiClient.class);
    private final WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), OWNER, "clip.mp4", NOW);

    private static String segments(int... indexes) {
        return Arrays.stream(indexes).mapToObj(index -> "{\"index\":" + index + ",\"startMs\":" + index * 1500
                        + ",\"endMs\":" + (index + 1) * 1500 + ",\"zh\":\"家人们\",\"vi\":\"Bản nháp\"}")
                .collect(Collectors.joining(",", "{\"segments\":[", "]}"));
    }

    private ReviewTask waitingTask(String payload) {
        ReviewTask task = new ReviewTask(UUID.randomUUID(), run.getId(), UUID.randomUUID(), "APPROVAL_CHECKPOINT",
                payload, NOW);
        run.markWaitingApproval();
        when(reviewTasks.findById(task.getId())).thenReturn(Optional.of(task));
        when(runs.findByIdAndOwnerId(run.getId(), OWNER)).thenReturn(Optional.of(run));
        return task;
    }

    private List<VirtualAudience.Reaction> simulate(DubProperties dub, ReviewTask task, List<Line> lines) {
        return new VirtualAudience(reviewTasks, runs, gemini, dub).simulate(OWNER, task.getId(), lines);
    }

    private ResponseStatusException refusal(DubProperties dub, ReviewTask task, List<Line> lines) {
        return catchThrowableOfType(ResponseStatusException.class, () -> simulate(dub, task, lines));
    }

    private String unprocessableCode(ReviewTask task, List<Line> lines) {
        return catchThrowableOfType(UnprocessableEntityException.class, () -> simulate(dub(), task, lines)).getCode();
    }

    private static String answer(int leavesAt, String reason) {
        return Arrays.stream(Viewer.values()).map(viewer -> "{\"viewer\":\"" + viewer.key()
                        + "\",\"stays\":false,\"index\":" + leavesAt + ",\"reason\":\"" + reason + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    @Test
    void theLinesInTheBoxesAreSentAsDataWithTheTasksTimesAndWithoutTheEmptyOne() {
        when(gemini.generateJsonOnce(anyString(), anyString(), anyString())).thenReturn(answer(8, "Hơi lan man"));

        assertThat(simulate(dub(), waitingTask(segments(3, 7, 8)), LINES)).hasSize(5)
                .allSatisfy(reaction -> assertThat(reaction.leavesAt()).isEqualTo(8));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> schema = ArgumentCaptor.forClass(String.class);
        verify(gemini).generateJsonOnce(eq("audience"), prompt.capture(), schema.capture());
        assertThat(prompt.getValue())
                .endsWith("\nLines: [{\"index\":3,\"start\":4.5,\"end\":6.0,\"text\":\"Cả nhà ơi, xem này\"},"
                        + "{\"index\":8,\"start\":12.0,\"end\":13.5,\"text\":\"Nấu rất nhanh\"}]")
                .doesNotContain("家人们").doesNotContain("Bản nháp");
        for (Viewer viewer : Viewer.values()) {
            assertThat(prompt.getValue()).contains("\"viewer\":\"" + viewer.key() + "\"");
            assertThat(schema.getValue()).contains("\"" + viewer.key() + "\"");
        }
    }

    @Test
    void anUnknownOrForeignTaskIsNotFound() {
        ReviewTask task = waitingTask(segments(3, 7, 8));
        VirtualAudience audience = new VirtualAudience(reviewTasks, runs, gemini, dub());

        assertThatThrownBy(() -> audience.simulate(OWNER, UUID.randomUUID(), LINES))
                .isInstanceOf(NotFoundException.class).hasMessage("Review task not found");
        assertThatThrownBy(() -> audience.simulate(UUID.randomUUID(), task.getId(), LINES))
                .isInstanceOf(NotFoundException.class).hasMessage("Review task not found");
        verifyNoInteractions(gemini);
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
        verifyNoInteractions(gemini);
    }

    @Test
    void linesThatAreNotTheTasksAreABadRequest() {
        ReviewTask task = waitingTask(segments(3, 7, 8));

        for (List<Line> lines : List.of(LINES.subList(0, 2), LINES.reversed(),
                List.of(new Line(1, "a"), new Line(2, "b"), new Line(3, "c")),
                Collections.<Line>nCopies(3, null))) {
            assertThat(refusal(dub(), task, lines).getStatusCode().value()).isEqualTo(400);
        }
        verifyNoInteractions(gemini);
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
        verifyNoInteractions(gemini);
    }

    @Test
    void twentyThousandCharactersAreStillRead() {
        when(gemini.generateJsonOnce(anyString(), anyString(), anyString())).thenReturn(answer(3, "Hơi lan man"));
        List<Line> lines = List.of(new Line(3, "ấ".repeat(20_000)), new Line(7, ""), new Line(8, ""));

        assertThat(simulate(dub(), waitingTask(segments(3, 7, 8)), lines)).hasSize(5);
    }

    @Test
    void threeHundredLinesAreStillRead() {
        when(gemini.generateJsonOnce(anyString(), anyString(), anyString())).thenReturn(answer(300, "Hơi lan man"));
        int[] indexes = IntStream.rangeClosed(1, 300).toArray();
        List<Line> lines = Arrays.stream(indexes).mapToObj(index -> new Line(index, "Câu")).toList();

        assertThat(simulate(dub(), waitingTask(segments(indexes)), lines)).hasSize(5);
    }

    @Test
    void withDubbingOffTheAiIsNotAsked() {
        ResponseStatusException refused = refusal(dub(false, KEY, 13), waitingTask(segments(3, 7, 8)), LINES);

        assertThat(refused.getStatusCode().value()).isEqualTo(503);
        assertThat(refused.getBody().getProperties()).containsEntry("code", "dub_disabled");
        verifyNoInteractions(gemini);
    }

    @Test
    void failuresKeepTheirCodesAndNeitherLogsNorMessagesCarryText(CapturedOutput output) {
        when(gemini.generateJsonOnce(anyString(), anyString(), anyString()))
                .thenThrow(new GeminiException(GeminiException.Reason.QUOTA_EXCEEDED, "gemini-3.8-flash"))
                .thenThrow(new GeminiException(GeminiException.Reason.UNAVAILABLE, "gemini-3.8-flash"))
                .thenReturn(answer(7, "Hơi lan man"))
                .thenReturn("Hơi lan man");
        ReviewTask task = waitingTask(segments(3, 7, 8));

        for (String code : List.of("provider_quota_exceeded", "provider_unavailable", "answer_unusable",
                "answer_unusable")) {
            ResponseStatusException refused = refusal(dub(), task, LINES);
            assertThat(refused.getStatusCode().value()).isEqualTo("answer_unusable".equals(code) ? 502 : 503);
            assertThat(refused.getBody().getProperties()).containsEntry("code", code);
            assertThat(refused.getMessage()).doesNotContain("lan man").doesNotContain("nhà");
            assertThat(output).contains("outcome=" + code);
        }
        assertThat(output).doesNotContain("lan man").doesNotContain("nhà").doesNotContain("nhanh");
    }
}
