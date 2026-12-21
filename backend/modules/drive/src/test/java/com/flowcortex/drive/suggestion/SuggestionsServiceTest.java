package com.flowcortex.drive.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.domain.DriveRoles.ContentType;
import com.flowcortex.drive.suggestion.SuggestionsService.SuggestionView;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunResultView.Output;
import com.flowcortex.workflow.api.RunResultView.Step;
import com.flowcortex.workflow.api.RunResults;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SuggestionsServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(300);

    private final RunResults runResults = mock(RunResults.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final SuggestionsService service = new SuggestionsService(runResults, mediaJobs);

    @Test
    void listProjectsRecentRunsAndSignsMediaPreviewsOnly() {
        UUID ownerId = UUID.randomUUID();
        Step textStep = new Step(UUID.randomUUID(), 1, "echo", "inline", "completed", "Plain text output", NOW,
                List.of());
        Output image = new Output("poster.png", "flowcortex-media", "runs/1/poster.png", "image/png", 500L);
        Step mediaStep = new Step(UUID.randomUUID(), 2, "render_image", "remote", "completed", null, NOW,
                List.of(image));
        RunResultView run = new RunResultView(UUID.randomUUID(), ownerId, "Poster", null, NOW,
                List.of(textStep, mediaStep));
        when(runResults.recentCompletedRuns(ownerId, 10)).thenReturn(List.of(run));
        MediaDownload preview = new MediaDownload("https://signed.example/poster.png", EXPIRES);
        when(mediaJobs.presignedGet("flowcortex-media", "runs/1/poster.png", "poster.png")).thenReturn(preview);

        List<SuggestionView> views = service.list(ownerId, 10);

        assertThat(views).hasSize(2);
        assertThat(views.get(0).suggestion().kind()).isEqualTo(ContentType.IMAGE);
        assertThat(views.get(0).preview()).isEqualTo(preview);
        assertThat(views.get(1).suggestion().kind()).isEqualTo(ContentType.TEXT);
        assertThat(views.get(1).preview()).isNull();
    }
}
