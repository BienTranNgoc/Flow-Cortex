package com.flowcortex.drive.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.item.DriveItemRepository.UploadUsage;
import com.flowcortex.drive.item.DriveItemService.ItemPatch;
import com.flowcortex.drive.item.DriveItemService.ItemView;
import com.flowcortex.drive.item.DriveItemService.NewItem;
import com.flowcortex.drive.web.DriveCaller.Caller;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.StoredDriveFile;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunResultView.Output;
import com.flowcortex.workflow.api.RunResultView.Step;
import com.flowcortex.workflow.api.RunResults;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

/** Ordering of keep, insert and confirm around an uploaded file, and what a run output must be. */
class DriveItemServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");

    private final DriveItemRepository repository = mock(DriveItemRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final RunResults runResults = mock(RunResults.class);
    private final DriveItemService service = new DriveItemService(repository, mediaJobs, runResults,
            Clock.fixed(NOW, ZoneOffset.UTC), new DriveProperties(10_000L, 3L));

    private final Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());

    @BeforeEach
    void mediaIsOn() {
        when(mediaJobs.isEnabled()).thenReturn(true);
        when(mediaJobs.isDownloadable("flowcortex-media")).thenReturn(true);
        when(repository.uploadUsage(any())).thenReturn(new UploadUsage(0, 0));
        when(repository.insertUploadWithinQuota(any(), anyLong(), anyLong())).thenReturn(true);
    }

    private StoredDriveFile stored(UUID itemId) {
        return new StoredDriveFile("flowcortex-media", "drive/" + caller.spaceId() + "/" + itemId,
                itemId + ".png", "image/png", 1234, "image");
    }

    private NewItem upload(UUID uploadId) {
        return new NewItem("Logo", "image", "logo", null, uploadId, null);
    }

    private static DriveItemRow uploadRow(UUID spaceId, UUID itemId) {
        return new DriveItemRow(itemId, spaceId, UUID.randomUUID(), "Logo", "image", "logo", null, "upload",
                "flowcortex-media", "drive/" + spaceId + "/" + itemId, itemId + ".png", "image/png", 1234L, null,
                null, NOW, NOW);
    }

    @Test
    void anUploadItemIsKeptBeforeTheInsertAndConfirmedAfterIt() {
        UUID uploadId = UUID.randomUUID();
        doAnswer(call -> stored(call.getArgument(4)))
                .when(mediaJobs).keepDriveFile(any(), any(), any(), any(), any());

        DriveItemRow created = service.create(caller, upload(uploadId));

        InOrder order = inOrder(mediaJobs, repository);
        order.verify(mediaJobs).keepDriveFile(caller.userId(), uploadId, "image", caller.spaceId(), created.id());
        order.verify(repository).insertUploadWithinQuota(created, 3L, 10_000L);
        order.verify(mediaJobs).confirmDriveFile(stored(created.id()));
        assertThat(created.source()).isEqualTo("upload");
        assertThat(created.objectKey()).isEqualTo("drive/" + caller.spaceId() + "/" + created.id());
        assertThat(created.sizeBytes()).isEqualTo(1234L);
        verify(mediaJobs, never()).releaseDriveFile(any());
    }

    @Test
    void aFailedInsertReleasesTheCopy() {
        doAnswer(call -> stored(call.getArgument(4)))
                .when(mediaJobs).keepDriveFile(any(), any(), any(), any(), any());
        DataIntegrityViolationException failure = new DataIntegrityViolationException("boom");
        doThrow(failure).when(repository).insertUploadWithinQuota(any(), anyLong(), anyLong());

        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID()))).isSameAs(failure);

        verify(mediaJobs).releaseDriveFile(any(StoredDriveFile.class));
        verify(mediaJobs, never()).confirmDriveFile(any());
    }

    @Test
    void aConfirmFailingTwiceRemovesTheRowAndAnswers503() {
        doAnswer(call -> stored(call.getArgument(4)))
                .when(mediaJobs).keepDriveFile(any(), any(), any(), any(), any());
        doThrow(new IllegalStateException("store down")).when(mediaJobs).confirmDriveFile(any());

        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID())))
                .isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetailMessageCode()).isEqualTo("drive.storeUnavailable");
                });

        verify(mediaJobs, times(2)).confirmDriveFile(any());
        verify(repository).delete(eq(caller.spaceId()), any(UUID.class));
        verify(mediaJobs, never()).releaseDriveFile(any());
    }

    @Test
    void aConfirmThatSucceedsOnTheRetryKeepsTheItem() {
        doAnswer(call -> stored(call.getArgument(4)))
                .when(mediaJobs).keepDriveFile(any(), any(), any(), any(), any());
        doThrow(new IllegalStateException("blip")).doNothing().when(mediaJobs).confirmDriveFile(any());

        DriveItemRow created = service.create(caller, upload(UUID.randomUUID()));

        assertThat(created).isNotNull();
        verify(repository, never()).delete(any(), any());
    }

    @Test
    void aRefusedUploadWritesNoRow() {
        UploadRejectedException refusal = new UploadRejectedException("contentType",
                new LocalizedMessage("drive.contentType.mismatch"));
        when(mediaJobs.keepDriveFile(any(), any(), any(), any(), any())).thenThrow(refusal);

        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID()))).isSameAs(refusal);

        verify(repository, never()).insertUploadWithinQuota(any(), anyLong(), anyLong());
    }

    @Test
    void anUploadIntoAFullSpaceIsRefusedBeforeAnyCopy() {
        for (UploadUsage full : List.of(new UploadUsage(3, 10), new UploadUsage(1, 10_000))) {
            when(repository.uploadUsage(caller.spaceId())).thenReturn(full);

            assertQuotaRefusal();
        }

        verify(mediaJobs, never()).keepDriveFile(any(), any(), any(), any(), any());
    }

    @Test
    void anUploadThatWouldPassTheCapAfterTheCopyIsRefusedAndTheCopyReleased() {
        doAnswer(call -> stored(call.getArgument(4)))
                .when(mediaJobs).keepDriveFile(any(), any(), any(), any(), any());
        when(repository.insertUploadWithinQuota(any(), anyLong(), anyLong())).thenReturn(false);

        assertQuotaRefusal();

        verify(mediaJobs).releaseDriveFile(any(StoredDriveFile.class));
        verify(mediaJobs, never()).confirmDriveFile(any());
    }

    private void assertQuotaRefusal() {
        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID())))
                .isInstanceOfSatisfying(DriveValidationException.class,
                        e -> assertThat(e.errors()).containsEntry("uploadId", "drive.quotaExceeded"));
    }

    @Test
    void anUploadWithMediaOffIsRefusedWith503BeforeAnyStoreCall() {
        when(mediaJobs.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID())))
                .isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetailMessageCode()).isEqualTo("media.disabled");
                });

        verify(mediaJobs, never()).keepDriveFile(any(), any(), any(), any(), any());
    }

    @Test
    void deletingAnUploadItemReleasesItsCopyAndARunOutputItemReleasesNothing() {
        UUID uploadItem = UUID.randomUUID();
        when(repository.find(caller.spaceId(), uploadItem)).thenReturn(Optional.of(uploadRow(caller.spaceId(), uploadItem)));
        when(repository.delete(caller.spaceId(), uploadItem)).thenReturn(1);
        UUID outputItem = UUID.randomUUID();
        DriveItemRow pointer = new DriveItemRow(outputItem, caller.spaceId(), caller.userId(), "Clip", "video",
                "driver_video", null, "run_output", "flowcortex-media", "runs/r/steps/2/final.mp4", "final.mp4",
                "video/mp4", 99L, UUID.randomUUID(), 2, NOW, NOW);
        when(repository.find(caller.spaceId(), outputItem)).thenReturn(Optional.of(pointer));
        when(repository.delete(caller.spaceId(), outputItem)).thenReturn(1);

        service.delete(caller, uploadItem);
        verify(mediaJobs).releaseDriveFile(new StoredDriveFile("flowcortex-media",
                "drive/" + caller.spaceId() + "/" + uploadItem, uploadItem + ".png", "image/png", 1234, "image"));

        org.mockito.Mockito.clearInvocations(mediaJobs);
        service.delete(caller, outputItem);
        verify(mediaJobs, never()).releaseDriveFile(any());
    }

    @Test
    void deletingAnItemOfAnotherSpaceOrAnUnknownIdIs404AndReleasesNothing() {
        UUID id = UUID.randomUUID();
        when(repository.find(caller.spaceId(), id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(caller, id)).isInstanceOf(NotFoundException.class);

        verify(mediaJobs, never()).releaseDriveFile(any());
    }

    private RunResultView completedRun(UUID ownerId, Step... steps) {
        return new RunResultView(UUID.randomUUID(), ownerId, "Dub", "text", NOW, List.of(steps));
    }

    private static Step videoStep(String status) {
        return new Step(UUID.randomUUID(), 2, "render_video", "remote", status, null, NOW,
                List.of(new Output("final.mp4", "flowcortex-media", "runs/r/steps/2/final.mp4", "video/mp4", 99L)));
    }

    private NewItem runOutput(UUID runId, int stepOrder, String name, String contentType) {
        return new NewItem("Clip", contentType, "video".equals(contentType) ? "driver_video" : "logo", null, null,
                new DriveItemService.RunOutput(runId, stepOrder, name));
    }

    @Test
    void aRunOutputMustBeADownloadableOutputOfTheCallersCompletedRunOfTheSameKind() {
        RunResultView run = completedRun(caller.userId(), videoStep("completed"));
        when(runResults.completedRun(run.runId())).thenReturn(Optional.of(run));

        DriveItemRow created = service.create(caller, runOutput(run.runId(), 2, "final.mp4", "video"));

        assertThat(created.source()).isEqualTo("run_output");
        assertThat(created.objectKey()).isEqualTo("runs/r/steps/2/final.mp4");
        assertThat(created.runId()).isEqualTo(run.runId());
        assertThat(created.stepOrder()).isEqualTo(2);
        verify(mediaJobs, never()).keepDriveFile(any(), any(), any(), any(), any());

        assertRefusedOnRunOutput(runOutput(run.runId(), 2, "final.mp4", "image"));
        assertRefusedOnRunOutput(runOutput(run.runId(), 2, "other.mp4", "video"));
        assertRefusedOnRunOutput(runOutput(run.runId(), 9, "final.mp4", "video"));

        RunResultView another = completedRun(UUID.randomUUID(), videoStep("completed"));
        when(runResults.completedRun(another.runId())).thenReturn(Optional.of(another));
        assertThatThrownBy(() -> service.create(caller, runOutput(another.runId(), 2, "final.mp4", "video")))
                .isInstanceOf(NotFoundException.class);

        UUID unknown = UUID.randomUUID();
        when(runResults.completedRun(unknown)).thenReturn(Optional.empty());
        assertRefusedOnRunOutput(runOutput(unknown, 2, "final.mp4", "video"));

        RunResultView stepNotDone = completedRun(caller.userId(), videoStep("running"));
        when(runResults.completedRun(stepNotDone.runId())).thenReturn(Optional.of(stepNotDone));
        assertRefusedOnRunOutput(runOutput(stepNotDone.runId(), 2, "final.mp4", "video"));
    }

    private void assertRefusedOnRunOutput(NewItem item) {
        assertThatThrownBy(() -> service.create(caller, item))
                .isInstanceOfSatisfying(DriveValidationException.class,
                        e -> assertThat(e.errors()).containsEntry("runOutput", "drive.runOutput.invalid"));
    }

    @Test
    void aTextItemIsStoredTrimmedWithItsText() {
        DriveItemRow created = service.create(caller,
                new NewItem("  Voice  ", "text", "brand_voice_text", "Warm and direct", null, null));

        assertThat(created.name()).isEqualTo("Voice");
        assertThat(created.textValue()).isEqualTo("Warm and direct");
        assertThat(created.source()).isEqualTo("text");
        assertThat(created.objectKey()).isNull();
        verify(repository).insert(created);
        verifyNoInteractions(runResults);
    }

    @Test
    void aRuleViolationIsRefusedBeforeAnyStoreOrDatabaseCall() {
        assertThatThrownBy(() -> service.create(caller,
                new NewItem("   ", "image", "company_bio", null, UUID.randomUUID(), null)))
                .isInstanceOfSatisfying(DriveValidationException.class, e -> assertThat(e.errors())
                        .containsEntry("name", "drive.name.invalid")
                        .containsEntry("semanticRole", "drive.role.mismatch"));

        verify(repository, never()).insert(any());
        verify(mediaJobs, never()).keepDriveFile(any(), any(), any(), any(), any());
    }

    @Test
    void listValidatesFiltersAndReturnsPageView() {
        DriveItemRow row = uploadRow(caller.spaceId(), UUID.randomUUID());
        when(repository.page(caller.spaceId(), "logo", "image", 0, 20)).thenReturn(List.of(row));
        when(repository.count(caller.spaceId(), "logo", "image")).thenReturn(1L);

        PageView<DriveItemRow> filtered = service.list(caller.spaceId(), "logo", "image", 0, 20);
        assertThat(filtered.items()).containsExactly(row);
        assertThat(filtered.total()).isEqualTo(1L);

        when(repository.page(caller.spaceId(), null, null, 0, 10)).thenReturn(List.of());
        when(repository.count(caller.spaceId(), null, null)).thenReturn(0L);
        assertThat(service.list(caller.spaceId(), null, null, 0, 10).items()).isEmpty();

        assertThatThrownBy(() -> service.list(caller.spaceId(), "unknown_role", "unknown_type", 0, 20))
                .isInstanceOfSatisfying(DriveValidationException.class, e -> assertThat(e.errors())
                        .containsEntry("role", "drive.value.invalid")
                        .containsEntry("contentType", "drive.value.invalid"));
    }

    @Test
    void updateHandlesNoOpPatchValidationErrorNotFoundAndSuccess() {
        UUID id = UUID.randomUUID();
        DriveItemRow textRow = new DriveItemRow(id, caller.spaceId(), caller.userId(), "Voice", "text",
                "brand_voice_text", "Old", DriveItemRow.SOURCE_TEXT, null, null, null, null, null, null, null,
                NOW, NOW);
        DriveItemRow updatedRow = new DriveItemRow(id, caller.spaceId(), caller.userId(), "New Voice", "text",
                "company_bio", "New text", DriveItemRow.SOURCE_TEXT, null, null, null, null, null, null, null,
                NOW, NOW);

        when(repository.find(caller.spaceId(), id)).thenReturn(Optional.of(textRow));
        assertThat(service.update(caller, id, new ItemPatch(null, null, null))).isSameAs(textRow);
        verify(repository, never()).update(any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.update(caller, id, new ItemPatch("   ", null, null)))
                .isInstanceOfSatisfying(DriveValidationException.class,
                        e -> assertThat(e.errors()).containsEntry("name", "drive.name.invalid"));

        when(repository.update(caller.spaceId(), id, "New Voice", null, null, NOW)).thenReturn(0);
        assertThatThrownBy(() -> service.update(caller, id, new ItemPatch("  New Voice  ", null, null)))
                .isInstanceOf(NotFoundException.class);

        when(repository.update(caller.spaceId(), id, "New Voice", "company_bio", "New text", NOW)).thenReturn(1);
        when(repository.find(caller.spaceId(), id)).thenReturn(Optional.of(textRow), Optional.of(updatedRow));
        assertThat(service.update(caller, id, new ItemPatch(" New Voice ", "company_bio", "New text")))
                .isSameAs(updatedRow);
    }

    @Test
    void viewSignsMediaAndSkipsSigningForText() {
        DriveItemRow media = uploadRow(caller.spaceId(), UUID.randomUUID());
        MediaDownload download = new MediaDownload("https://signed.example/logo.png", NOW.plusSeconds(300));
        when(mediaJobs.presignedGet(media.bucket(), media.objectKey(), media.fileName())).thenReturn(download);

        ItemView mediaView = service.view(media);
        assertThat(mediaView.download()).isEqualTo(download);
        assertThat(media.isMedia()).isTrue();

        DriveItemRow text = new DriveItemRow(UUID.randomUUID(), caller.spaceId(), caller.userId(), "Voice", "text",
                "brand_voice_text", "Warm", DriveItemRow.SOURCE_TEXT, null, null, null, null, null, null, null,
                NOW, NOW);
        ItemView textView = service.view(text);
        assertThat(textView.download()).isNull();
        assertThat(text.isMedia()).isFalse();
    }

    @Test
    void deleteHandlesZeroMatchedAndSwallowsReleaseError() {
        UUID id = UUID.randomUUID();
        DriveItemRow row = uploadRow(caller.spaceId(), id);
        when(repository.find(caller.spaceId(), id)).thenReturn(Optional.of(row));
        when(repository.delete(caller.spaceId(), id)).thenReturn(0);

        assertThatThrownBy(() -> service.delete(caller, id)).isInstanceOf(NotFoundException.class);

        when(repository.delete(caller.spaceId(), id)).thenReturn(1);
        doThrow(new IllegalStateException("s3 error")).when(mediaJobs).releaseDriveFile(any());
        service.delete(caller, id);
        verify(mediaJobs).releaseDriveFile(any());
    }

    @Test
    void uploadStoreUnavailableAndCleanupFailuresAreHandled() {
        when(mediaJobs.keepDriveFile(any(), any(), any(), any(), any()))
                .thenThrow(new MediaStoreUnavailableException("down", new RuntimeException()));

        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID())))
                .isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetailMessageCode()).isEqualTo("drive.storeUnavailable");
                });

        doAnswer(call -> stored(call.getArgument(4)))
                .when(mediaJobs).keepDriveFile(any(), any(), any(), any(), any());
        when(repository.insertUploadWithinQuota(any(), anyLong(), anyLong())).thenReturn(false);
        doThrow(new IllegalStateException("release failed")).when(mediaJobs).releaseDriveFile(any());

        assertQuotaRefusal();

        when(repository.insertUploadWithinQuota(any(), anyLong(), anyLong())).thenReturn(true);
        doThrow(new IllegalStateException("confirm failed")).when(mediaJobs).confirmDriveFile(any());
        doThrow(new IllegalStateException("delete failed")).when(repository).delete(any(), any());

        assertThatThrownBy(() -> service.create(caller, upload(UUID.randomUUID())))
                .isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getDetailMessageCode()).isEqualTo("drive.storeUnavailable");
                });
    }

    @Test
    void runOutputRefusesNonDownloadableBucketAndOverlongFileName() {
        RunResultView run = completedRun(caller.userId(), videoStep("completed"));
        when(runResults.completedRun(run.runId())).thenReturn(Optional.of(run));
        when(mediaJobs.isDownloadable("flowcortex-media")).thenReturn(false);
        assertRefusedOnRunOutput(runOutput(run.runId(), 2, "final.mp4", "video"));

        when(mediaJobs.isDownloadable("flowcortex-media")).thenReturn(true);
        String longName = "a".repeat(256) + ".mp4";
        Step longStep = new Step(UUID.randomUUID(), 2, "render_video", "remote", "completed", null, NOW,
                List.of(new Output(longName, "flowcortex-media", "runs/r/steps/2/long.mp4", "video/mp4", 99L)));
        RunResultView longRun = completedRun(caller.userId(), longStep);
        when(runResults.completedRun(longRun.runId())).thenReturn(Optional.of(longRun));
        assertRefusedOnRunOutput(runOutput(longRun.runId(), 2, longName, "video"));
    }
}
