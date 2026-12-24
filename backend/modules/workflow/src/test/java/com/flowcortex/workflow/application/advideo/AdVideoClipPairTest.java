package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.domain.RunStep;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdVideoClipPairTest {

    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");

    @Test
    void matchesShowroomAndMcLayoutsAndInspectsPairHelpers() {
        UUID runId = UUID.randomUUID();
        List<RunStep> showroom = showroomSteps(runId, "{step:3}", "{step:3}");

        Optional<AdVideoClipPair.Pair> matched = AdVideoClipPair.match(AdVideoWorkflow.ID, showroom);
        assertThat(matched).isPresent();
        AdVideoClipPair.Pair pair = matched.get();
        assertThat(pair.prerequisitesCompleted()).isTrue();
        assertThat(pair.siblingOf(pair.firstClip().getId())).contains(pair.secondClip());
        assertThat(pair.siblingOf(pair.secondClip().getId())).contains(pair.firstClip());
        assertThat(pair.siblingOf(UUID.randomUUID())).isEmpty();

        assertThat(pair.siblingFailed(pair.firstClip().getId())).isFalse();
        assertThat(pair.siblingFailed(pair.secondClip().getId())).isFalse();
        assertThat(pair.siblingFailed(UUID.randomUUID())).isFalse();

        pair.secondClip().markRunning(NOW);
        pair.secondClip().markError(null, "err", NOW);
        assertThat(pair.siblingFailed(pair.firstClip().getId())).isTrue();
        assertThat(pair.siblingFailed(pair.secondClip().getId())).isFalse();

        pair.firstClip().markRunning(NOW);
        pair.firstClip().markError(null, "err", NOW);
        assertThat(pair.siblingFailed(pair.secondClip().getId())).isTrue();

        List<RunStep> mc = mcSteps(runId, "{step:4}", "{step:4}");
        Optional<AdVideoClipPair.Pair> mcPair = AdVideoClipPair.match(AdVideoWorkflow.MC_ID, mc);
        assertThat(mcPair).isPresent();
        assertThat(mcPair.get().prerequisites()).hasSize(6);
        assertThat(mcPair.get().prerequisitesCompleted()).isFalse();
    }

    @Test
    void theClipsOfAFilmNeverPairSoTheyRunInOrder() {
        UUID runId = UUID.randomUUID();
        List<RunStep> film = List.of(
                step(runId, 1, "generate_video", null),
                step(runId, 2, "generate_video", null),
                step(runId, 3, "generate_video", null),
                step(runId, 4, "concat_video", null));

        assertThat(AdVideoClipPair.match(AdVideoWorkflow.FILM_ID, film)).isEmpty();
    }

    @Test
    void rejectsNonAdVideoOrInvalidStepLayouts() {
        UUID runId = UUID.randomUUID();
        assertThat(AdVideoClipPair.match(UUID.randomUUID(), showroomSteps(runId, "{step:3}", "{step:3}"))).isEmpty();
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, null)).isEmpty();
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, List.of(step(runId, 1, "generate_script", null))))
                .isEmpty();

        List<RunStep> duplicateOrder = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 1, "approval", null),
                step(runId, 3, "generate_storyboard", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 5, "generate_video", "{step:3}"),
                step(runId, 6, "generate_video", "{step:3}"));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, duplicateOrder)).isEmpty();

        List<RunStep> missingPrereq = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 3, "generate_storyboard", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 5, "generate_video", "{step:3}"),
                step(runId, 6, "generate_video", "{step:3}"),
                step(runId, 7, "render_video", null));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, missingPrereq)).isEmpty();

        List<RunStep> missingSecondClip = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 2, "approval", null),
                step(runId, 3, "generate_storyboard", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 5, "generate_video", "{step:3}"),
                step(runId, 7, "render_video", null));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, missingSecondClip)).isEmpty();

        List<RunStep> missingFirstClip = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 2, "approval", null),
                step(runId, 3, "generate_storyboard", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 6, "generate_video", "{step:3}"),
                step(runId, 7, "render_video", null));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, missingFirstClip)).isEmpty();

        List<RunStep> wrongStoryboardType = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 2, "approval", null),
                step(runId, 3, "other", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 5, "generate_video", "{step:3}"),
                step(runId, 6, "generate_video", "{step:3}"));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, wrongStoryboardType)).isEmpty();

        List<RunStep> wrongFirstClipType = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 2, "approval", null),
                step(runId, 3, "generate_storyboard", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 5, "other", "{step:3}"),
                step(runId, 6, "generate_video", "{step:3}"));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, wrongFirstClipType)).isEmpty();

        List<RunStep> wrongSecondClipType = List.of(
                step(runId, 1, "generate_script", null),
                step(runId, 2, "approval", null),
                step(runId, 3, "generate_storyboard", null),
                step(runId, 4, "generate_speech", null),
                step(runId, 5, "generate_video", "{step:3}"),
                step(runId, 6, "other", "{step:3}"));
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, wrongSecondClipType)).isEmpty();

        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, showroomSteps(runId, "{step:2}", "{step:3}"))).isEmpty();
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, showroomSteps(runId, "{step:3}", "{input}"))).isEmpty();
        assertThat(AdVideoClipPair.match(AdVideoWorkflow.ID, showroomSteps(runId, null, "{step:3}"))).isEmpty();
    }

    private static List<RunStep> showroomSteps(UUID runId, String ref5, String ref6) {
        return List.of(
                completed(runId, 1, "generate_script", null),
                completed(runId, 2, "APPROVAL_CHECKPOINT", null),
                completed(runId, 3, "generate_storyboard", null),
                completed(runId, 4, "generate_speech", null),
                step(runId, 5, "generate_video", ref5),
                step(runId, 6, "generate_video", ref6));
    }

    private static List<RunStep> mcSteps(UUID runId, String ref7, String ref8) {
        return List.of(
                completed(runId, 1, "generate_script", null),
                completed(runId, 2, "APPROVAL_CHECKPOINT", null),
                completed(runId, 3, "generate_speech", null),
                completed(runId, 4, "generate_storyboard", null),
                completed(runId, 5, "generate_keyframe", null),
                step(runId, 6, "APPROVAL_CHECKPOINT", null),
                step(runId, 7, "generate_video", ref7),
                step(runId, 8, "generate_video", ref8));
    }

    private static RunStep completed(UUID runId, int order, String type, String inputRef) {
        RunStep s = step(runId, order, type, inputRef);
        s.markRunning(NOW);
        s.markCompleted(null, "{}", NOW);
        return s;
    }

    private static RunStep step(UUID runId, int order, String type, String inputRef) {
        return new RunStep(UUID.randomUUID(), runId, (short) order, type, null, null, inputRef);
    }
}
