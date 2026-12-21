package com.flowcortex.asset.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.application.RunResults.RunResult;
import com.flowcortex.asset.domain.AssetRequestRejected;
import com.flowcortex.asset.domain.RegistrationView;
import com.flowcortex.asset.infrastructure.RunResultQueries;
import com.flowcortex.asset.infrastructure.RunResultQueries.RunResultRow;
import com.flowcortex.asset.infrastructure.RunResultQueries.ThumbnailRow;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.AssetFiles.Disposition;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RunResultsTest {

    private final RunResultQueries queries = mock(RunResultQueries.class);
    private final AssetFiles files = mock(AssetFiles.class);
    private final AssetViews views = new AssetViews(files);
    private final RunResults runResults = new RunResults(queries, views);

    private final UUID spaceId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();

    @Test
    void resultsDeduplicatesStripsMapsThumbnailsAndFiltersUnsignableOnes() {
        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        UUID okThumb = UUID.randomUUID();
        UUID badThumb = UUID.randomUUID();
        when(queries.results(spaceId, ownerId, List.of(run1, run2))).thenReturn(List.of(
                new RunResultRow(run1, 2, List.of("image", "video"), List.of(
                        new ThumbnailRow(okThumb, "Frame", "image/png", "media", "k/ok.png"),
                        new ThumbnailRow(badThumb, "Broken", "image/png", "foreign", "k/bad.png")), "done"),
                new RunResultRow(run2, 0, List.of(), List.of(), null)));
        when(files.sign(eq("media"), eq("k/ok.png"), eq(Disposition.INLINE), any(), eq("image/png")))
                .thenReturn(new AssetFileLink("https://cdn.example/ok", Instant.parse("2026-11-11T12:00:00Z")));
        when(files.sign(eq("foreign"), eq("k/bad.png"), eq(Disposition.INLINE), any(), eq("image/png")))
                .thenThrow(new IllegalArgumentException("foreign bucket"));

        List<RunResult> results = runResults.results(spaceId, ownerId,
                List.of(" " + run1 + " ", run2.toString(), run1.toString()));

        assertThat(results).hasSize(2);
        assertThat(results.get(0)).isEqualTo(new RunResult(run1, 2, List.of("image", "video"),
                List.of("https://cdn.example/ok"), RegistrationView.DONE));
        assertThat(results.get(1)).isEqualTo(new RunResult(run2, 0, List.of(), List.of(), RegistrationView.NONE));
    }

    @Test
    void resultsRejectsNullEmptyMalformedNullElementAndOverLimitInputs() {
        List<String> tooMany = IntStream.range(0, RunResults.MAX_RUNS + 1)
                .mapToObj(i -> UUID.randomUUID().toString())
                .toList();

        assertThatThrownBy(() -> runResults.results(spaceId, ownerId, null))
                .isInstanceOf(AssetRequestRejected.class)
                .extracting(e -> ((AssetRequestRejected) e).parameter()).isEqualTo("runId");
        assertThatThrownBy(() -> runResults.results(spaceId, ownerId, List.of()))
                .isInstanceOf(AssetRequestRejected.class);
        assertThatThrownBy(() -> runResults.results(spaceId, ownerId, Arrays.asList((String) null)))
                .isInstanceOf(AssetRequestRejected.class);
        assertThatThrownBy(() -> runResults.results(spaceId, ownerId, List.of("not-a-uuid")))
                .isInstanceOf(AssetRequestRejected.class);
        assertThatThrownBy(() -> runResults.results(spaceId, ownerId, tooMany))
                .isInstanceOf(AssetRequestRejected.class);
    }
}
