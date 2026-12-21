package com.flowcortex.drive.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.domain.DriveRoles.ContentType;
import com.flowcortex.drive.domain.MemoryFilter;
import com.flowcortex.drive.domain.MemoryFilter.SizeBucket;
import com.flowcortex.drive.memory.MemoryResultRepository.Flag;
import com.flowcortex.drive.memory.MemoryResultRepository.Page;
import com.flowcortex.drive.memory.MemoryResultRepository.Stored;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunResults;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MemoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(300);

    private final MemoryResultRepository memory = mock(MemoryResultRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final RunResults runResults = mock(RunResults.class);
    private final MemoryService service = new MemoryService(memory, mediaJobs, runResults);

    private final UUID spaceId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();

    private Stored stored(ContentType kind, boolean pinned) {
        return new Stored(UUID.randomUUID(), spaceId, ownerId, UUID.randomUUID(), UUID.randomUUID(), 1, "k",
                kind, "Title", kind == ContentType.TEXT ? "Preview" : null,
                kind == ContentType.TEXT ? null : "media-bucket",
                kind == ContentType.TEXT ? null : "runs/1/a.png",
                kind == ContentType.TEXT ? null : "a.png",
                kind == ContentType.TEXT ? null : "image/png",
                100L, NOW, pinned, false, NOW, NOW);
    }

    @Test
    void listSignsMediaEntriesAndLeavesTextEntriesUnsigned() {
        MemoryFilter filter = MemoryFilter.parse(null, null, null, null, null, null, null, 0, 20, NOW).filter();
        Stored textRow = stored(ContentType.TEXT, false);
        Stored mediaRow = stored(ContentType.IMAGE, true);

        when(memory.list(spaceId, filter)).thenReturn(new Page(List.of(textRow, mediaRow), 2L));
        when(memory.bucketCounts(spaceId, filter)).thenReturn(Map.of(
                SizeBucket.LT_1MB, 2L, SizeBucket.BETWEEN_1_AND_50MB, 0L, SizeBucket.GT_50MB, 0L));
        when(memory.pinned(spaceId, MemoryService.PINNED_STRIP)).thenReturn(List.of(mediaRow));
        when(mediaJobs.presignedGet("media-bucket", "runs/1/a.png", "a.png"))
                .thenReturn(new MediaDownload("https://signed.example/a.png", EXPIRES));

        MemoryListResponse response = service.list(spaceId, filter);

        assertThat(response.total()).isEqualTo(2L);
        assertThat(response.page()).isZero();
        assertThat(response.pageSize()).isEqualTo(20);
        assertThat(response.sizeBuckets()).isEqualTo(new MemoryListResponse.SizeBuckets(2L, 0L, 0L));
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).url()).isNull();
        assertThat(response.items().get(0).urlExpiresAt()).isNull();
        assertThat(response.items().get(0).kind()).isEqualTo("text");
        assertThat(response.items().get(1).url()).isEqualTo("https://signed.example/a.png");
        assertThat(response.items().get(1).urlExpiresAt()).isEqualTo(EXPIRES);
        assertThat(response.pinned()).hasSize(1);
    }

    @Test
    void setFlagSucceedsWhenRowMatchedAndThrowsNotFoundWhenZero() {
        UUID id = UUID.randomUUID();
        when(memory.setFlag(spaceId, id, Flag.PINNED, true)).thenReturn(1);
        service.setFlag(spaceId, id, Flag.PINNED, true);
        verify(memory).setFlag(spaceId, id, Flag.PINNED, true);

        when(memory.setFlag(spaceId, id, Flag.HIDDEN, true)).thenReturn(0);
        assertThatThrownBy(() -> service.setFlag(spaceId, id, Flag.HIDDEN, true))
                .isInstanceOfSatisfying(NotFoundException.class,
                        e -> assertThat(e.getDetail().code()).isEqualTo("drive.memory.notFound"));
    }

    @Test
    void textReturnsFullStepOutputForTextEntry() {
        Stored textRow = stored(ContentType.TEXT, false);
        when(memory.find(spaceId, textRow.id())).thenReturn(Optional.of(textRow));
        when(runResults.stepOutput(ownerId, textRow.runId(), textRow.stepOrder()))
                .thenReturn(Optional.of("Full generated text"));

        MemoryTextResponse response = service.text(spaceId, ownerId, textRow.id());

        assertThat(response.text()).isEqualTo("Full generated text");
    }

    @Test
    void textThrowsNotFoundWhenMissingOrMediaOrStepOutputGone() {
        UUID missingId = UUID.randomUUID();
        when(memory.find(spaceId, missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.text(spaceId, ownerId, missingId))
                .isInstanceOf(NotFoundException.class);

        Stored mediaRow = stored(ContentType.IMAGE, false);
        when(memory.find(spaceId, mediaRow.id())).thenReturn(Optional.of(mediaRow));
        assertThatThrownBy(() -> service.text(spaceId, ownerId, mediaRow.id()))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(runResults);

        Stored textRow = stored(ContentType.TEXT, false);
        when(memory.find(spaceId, textRow.id())).thenReturn(Optional.of(textRow));
        when(runResults.stepOutput(ownerId, textRow.runId(), textRow.stepOrder())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.text(spaceId, ownerId, textRow.id()))
                .isInstanceOf(NotFoundException.class);
    }
}
