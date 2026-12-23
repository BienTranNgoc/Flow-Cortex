package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.CoverImages;
import com.flowcortex.workflow.api.CoverImages.Cover;
import com.flowcortex.workflow.application.WorkflowShowcases.Sample;
import com.flowcortex.workflow.application.WorkflowShowcases.SampleFile;
import com.flowcortex.workflow.application.WorkflowShowcases.SamplePreview;
import com.flowcortex.workflow.application.WorkflowShowcases.Showcase;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowShowcaseStore;
import com.flowcortex.workflow.infrastructure.WorkflowShowcaseStore.ShowcaseRow;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** What a showcase may show, to whom, and which runs and images can be chosen. */
class WorkflowShowcasesTest {

    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final String BUCKET = "flowcortex-media";

    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final WorkflowWriteAccess writeAccess = mock(WorkflowWriteAccess.class);
    private final WorkflowShowcaseStore store = mock(WorkflowShowcaseStore.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final CoverImages covers = mock(CoverImages.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final PrivateEntryGuard privateEntries = mock(PrivateEntryGuard.class);
    private final WorkflowShowcases showcases = new WorkflowShowcases(workflows, writeAccess, store, runs, steps,
            covers, mediaJobs, new StepExecutorRegistry(mediaJobs, Clock.systemUTC()), new SampleInputGuard(mediaJobs),
            privateEntries, new TransactionTemplate(mock(PlatformTransactionManager.class)));

    private final UUID owner = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final UUID assetId = UUID.randomUUID();
    private UUID cover;
    private String pinnedHash;

    @BeforeEach
    void everyoneCanReadTheWorkflow() {
        when(workflows.findVisibleTo(any(), any()))
                .thenReturn(Optional.of(new Workflow(workflowId, owner, "Demo", true)));
        when(mediaJobs.isDownloadable(BUCKET)).thenReturn(true);
        when(mediaJobs.presignedGet(anyString(), anyString(), anyString()))
                .thenReturn(new MediaDownload("https://signed", NOW));
        when(store.find(anyCollection())).thenAnswer(
                call -> List.of(new ShowcaseRow(workflowId, owner, cover, runId, pinnedHash)));
        doAnswer(call -> pinnedHash = call.getArgument(2)).when(store).setSample(any(), any(), any());
        completedRun("in");
    }

    @Test
    void aViewerGetsTheLinkAndTheTextButNeitherId() {
        cover = assetId;
        when(covers.links(anyCollection())).thenReturn(Map.of(new Cover(owner, assetId), "https://cover"));
        lastStep("a caption", null);
        pin();

        assertThat(showcases.one(viewer, workflowId)).isEqualTo(
                new Showcase(workflowId, "https://cover", null, new Sample(null, "a caption", List.of())));
        assertThat(showcases.one(owner, workflowId)).isEqualTo(
                new Showcase(workflowId, "https://cover", assetId, new Sample(runId, "a caption", List.of())));
    }

    @Test
    void aRunThatReadAPrivateDataStoreEntryIsRefusedAndTakenDownWhenTheMarkGoes() {
        lastStep("a caption", null);
        pin();
        assertThat(showcases.one(viewer, workflowId).sample()).isNotNull();

        when(privateEntries.privateKeys(anyCollection())).thenReturn(Map.of(runId, "notes"));

        assertThat(showcases.one(viewer, workflowId).sample()).isNull();
        assertUnprocessable(() -> showcases.previewSample(owner, workflowId, runId), "workflow.sample.privateEntry");
        assertUnprocessable(() -> showcases.pinSample(owner, workflowId, runId, pinnedHash),
                "workflow.sample.privateEntry");
    }

    @Test
    void thePreviewIsWhatAViewerGets() {
        lastStep("x".repeat(WorkflowShowcases.DETAIL_TEXT_MAX + 5), null);

        SamplePreview preview = showcases.previewSample(owner, workflowId, runId);
        showcases.pinSample(owner, workflowId, runId, preview.contentHash());

        assertThat(showcases.one(viewer, workflowId).sample()).isEqualTo(preview.sample());
    }

    @Test
    void aResultThatChangedAfterThePreviewIsNotPinned() {
        lastStep("the first result", null);
        String confirmed = showcases.previewSample(owner, workflowId, runId).contentHash();
        lastStep("the second result", null);

        assertThatThrownBy(() -> showcases.pinSample(owner, workflowId, runId, confirmed))
                .isInstanceOf(ConflictException.class);

        verify(store, never()).setSample(any(), any(), any());
    }

    @Test
    void aFileThatWasReplacedAfterThePreviewIsNotPinned() {
        lastStep("{}", "[" + file("out.png", BUCKET, ownKey("attempts/1/out.png")) + "]");
        String confirmed = showcases.previewSample(owner, workflowId, runId).contentHash();
        lastStep("{}", "[" + file("out.png", BUCKET, ownKey("attempts/2/out.png")) + "]");

        assertThatThrownBy(() -> showcases.pinSample(owner, workflowId, runId, confirmed))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void aSampleEditedAfterItWasPinnedOrNeverConfirmedIsNotShown() {
        lastStep("the confirmed result", null);
        assertThat(showcases.one(viewer, workflowId).sample()).isNull();
        pin();
        assertThat(showcases.one(viewer, workflowId).sample()).isNotNull();

        lastStep("an edit nobody confirmed", null);

        assertThat(showcases.one(viewer, workflowId).sample()).isNull();
    }

    @Test
    void anUploadPassedThroughIsRefused() {
        for (String type : List.of("ingest_image", "ingest_video")) {
            lastStep(type, "{}", "[" + file("image", BUCKET, ownKey("attempts/1/image")) + "]");
            assertNothingToShow();
        }
        verify(mediaJobs, never()).presignedGet(anyString(), anyString(), anyString());
    }

    @Test
    void aFileWithTheContentOfAnUploadIsRefused() {
        String output = ownKey("attempts/1/out.png");
        lastStep("{}", "[" + file("out.png", BUCKET, output) + "]");
        when(mediaJobs.boundRunInputs(runId)).thenReturn(List.of(new MediaAssetInput(UUID.randomUUID(),
                new MediaJobInput("image_1", BUCKET, "runs/" + runId + "/inputs/image_1"))));
        when(mediaJobs.openDownloadable(BUCKET, "runs/" + runId + "/inputs/image_1"))
                .thenAnswer(call -> new ByteArrayInputStream(new byte[70_000]));

        when(mediaJobs.openDownloadable(BUCKET, output))
                .thenAnswer(call -> new ByteArrayInputStream(new byte[70_000]));
        assertNothingToShow();

        byte[] changed = new byte[70_000];
        changed[69_999] = 1;
        when(mediaJobs.openDownloadable(BUCKET, output)).thenAnswer(call -> new ByteArrayInputStream(changed));
        assertThat(showcases.previewSample(owner, workflowId, runId).sample().files()).hasSize(1);

        when(mediaJobs.openDownloadable(BUCKET, output)).thenThrow(new MediaStoreUnavailableException("gone", null));
        assertUnprocessable(() -> showcases.previewSample(owner, workflowId, runId), "workflow.sample.filesUnchecked");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"t\":\"My salary is\\n42 million, tell nobody\"}",
        "Result: {\"t\":\"{\\\"u\\\":\\\"My salary is\\\\n42 million, tell nobody\\\"}\"}",
        "My salary is\r\n42 million, tell nobody",
        "MY SALARY IS\n42 MILLION, TELL NOBODY",
        "My  salary is 42\u00a0million, tell nobody",
        "My sal\u200bary is \uff14\uff12 million, tell nobody"})
    void anInputWrittenAnotherWayIsRefused(String output) {
        completedRun("My salary is\n42 million, tell nobody");
        lastStep(output, null);

        assertNothingToShow();
    }

    @Test
    void anInputIsRecognisedFromTwelveCharactersOnAndPerValueOfAForm() {
        completedRun("Nguyen Van An");
        lastStep("Dear Nguyen Van An, welcome", null);
        assertNothingToShow();

        completedRun("{\"tone\":\"warm\",\"client\":{\"name\":\"Nguyen Van An\"}}");
        assertNothingToShow();

        completedRun("same");
        lastStep(" Same\n", null);
        assertNothingToShow();

        completedRun("eleven char");
        lastStep("this has eleven char in it", null);
        assertThat(showcases.previewSample(owner, workflowId, runId).sample().text()).contains("eleven char");
    }

    /** The run's own input joins the answers with their labels, so no answer alone equals it. */
    @Test
    void anAnswerOfAnInputFormIsRefusedOnItsOwn() {
        WorkflowRun run = run(workflowId, "Topic: Tea\nClient: Nguyen Van An\nPhoto: my-passport.png", true)
                .withInputValues("{\"topic\":\"Tea\",\"client\":\"Nguyen Van An\",\"photo\":\"my-passport.png\"}");
        when(runs.findByIdAndOwnerId(runId, owner)).thenReturn(Optional.of(run));

        for (String output : List.of("tea", "Dear Nguyen Van An, welcome", "Read from my-passport.png")) {
            lastStep(output, null);
            assertNothingToShow();
        }
        lastStep("A cup of tea a day", null);
        assertThat(showcases.previewSample(owner, workflowId, runId).sample().text()).contains("cup of tea");
    }

    @Test
    void theFileOfAnyFileAnswerIsRefused() {
        String output = ownKey("attempts/1/out.png");
        lastStep("{}", "[" + file("out.png", BUCKET, output) + "]");
        List<MediaAssetInput> uploads = new ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String key = "runs/" + runId + "/inputs/image_" + index;
            uploads.add(new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("image_" + index, BUCKET, key)));
            byte[] content = {(byte) index};
            when(mediaJobs.openDownloadable(BUCKET, key)).thenAnswer(call -> new ByteArrayInputStream(content));
        }
        when(mediaJobs.boundRunInputs(runId)).thenReturn(uploads);
        when(mediaJobs.openDownloadable(BUCKET, output))
                .thenAnswer(call -> new ByteArrayInputStream(new byte[] {2}));

        assertNothingToShow();
    }

    @Test
    void aStepWithFilesShowsOnlyItsOwnDownloadableFilesAndNotItsText() {
        lastStep("{\"objectKey\":\"runs/x\"}", "[" + file("out.png", BUCKET, ownKey("out.png")) + ","
                + file("mid.png", "flowcortex-uploads", ownKey("mid.png")) + ","
                + file("stray.png", BUCKET, "runs/" + UUID.randomUUID() + "/steps/1/stray.png") + "]");
        pin();

        assertThat(showcases.one(viewer, workflowId).sample())
                .isEqualTo(new Sample(null, null, List.of(new SampleFile("out.png", "image/png", "https://signed"))));
    }

    @Test
    void aStepWhoseFilesCannotBeShownIsRefused() {
        lastStep("{\"objectKey\":\"runs/x\"}", "[" + file("mid.png", "flowcortex-uploads", "runs/k") + "]");

        assertNothingToShow();
    }

    @Test
    void cardsCutTheTextAndSkipWorkflowsTheCallerCannotRead() {
        UUID hidden = UUID.randomUUID();
        when(workflows.findVisibleIds(List.of(workflowId, hidden), viewer)).thenReturn(List.of(workflowId));
        lastStep("x".repeat(500), null);
        pin();

        List<Showcase> found = showcases.forCards(viewer, List.of(workflowId, hidden));

        assertThat(found).singleElement().satisfies(card -> assertThat(card.sample().text())
                .hasSize(WorkflowShowcases.CARD_TEXT_MAX + 1).endsWith("…"));
    }

    @Test
    void onlyACompletedRunOfThisWorkflowByItsOwnerCanBePinned() {
        lastStep("a caption", null);
        String hash = showcases.previewSample(owner, workflowId, runId).contentHash();

        when(runs.findByIdAndOwnerId(runId, owner)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> showcases.pinSample(owner, workflowId, runId, hash))
                .isInstanceOf(NotFoundException.class);

        when(runs.findByIdAndOwnerId(runId, owner)).thenReturn(Optional.of(run(UUID.randomUUID(), "in", true)));
        assertThatThrownBy(() -> showcases.pinSample(owner, workflowId, runId, hash))
                .isInstanceOf(NotFoundException.class);

        when(runs.findByIdAndOwnerId(runId, owner)).thenReturn(Optional.of(run(workflowId, "in", false)));
        assertThatThrownBy(() -> showcases.pinSample(owner, workflowId, runId, hash))
                .isInstanceOf(ConflictException.class);

        verify(store, never()).setSample(any(), any(), any());
    }

    @Test
    void anImageOutsideTheOwnersLibraryIsNotACover() {
        when(covers.links(anyCollection())).thenReturn(Map.of());

        assertThatThrownBy(() -> showcases.setCover(owner, workflowId, assetId)).isInstanceOf(NotFoundException.class);

        verify(store, never()).setCover(any(), any());
    }

    @Test
    void someoneWhoDoesNotOwnTheWorkflowChangesAndPreviewsNothing() {
        LocalizedStatusException refusal =
                new LocalizedStatusException(HttpStatus.FORBIDDEN, new LocalizedMessage("workflow.notOwner"));
        doThrow(refusal).when(writeAccess).lockForWrite(Caller.member(viewer), workflowId);
        doThrow(refusal).when(writeAccess).loadForOwnerRead(Caller.member(viewer), workflowId);

        assertThatThrownBy(() -> showcases.setCover(viewer, workflowId, null)).isSameAs(refusal);
        assertThatThrownBy(() -> showcases.previewSample(viewer, workflowId, runId)).isSameAs(refusal);
        assertThatThrownBy(() -> showcases.pinSample(viewer, workflowId, runId, "0")).isSameAs(refusal);
        assertThatThrownBy(() -> showcases.unpinSample(viewer, workflowId)).isSameAs(refusal);

        verify(store, never()).setCover(any(), any());
        verify(store, never()).setSample(any(), any(), any());
    }

    private void pin() {
        showcases.pinSample(owner, workflowId, runId,
                showcases.previewSample(owner, workflowId, runId).contentHash());
    }

    private void assertNothingToShow() {
        assertUnprocessable(() -> showcases.previewSample(owner, workflowId, runId), "workflow.sample.nothingToShow");
        assertUnprocessable(() -> showcases.pinSample(owner, workflowId, runId, "0"), "workflow.sample.nothingToShow");
    }

    private static void assertUnprocessable(ThrowingCallable call, String key) {
        assertThatThrownBy(call).isInstanceOfSatisfying(LocalizedStatusException.class, refused -> {
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(refused.getDetailMessageCode()).isEqualTo(key);
        });
    }

    private void completedRun(String input) {
        when(runs.findByIdAndOwnerId(runId, owner)).thenReturn(Optional.of(run(workflowId, input, true)));
    }

    private void lastStep(String output, String outputs) {
        lastStep("llm_text", output, outputs);
    }

    private void lastStep(String type, String output, String outputs) {
        RunStep step = new RunStep(UUID.randomUUID(), runId, (short) 1, type);
        step.markRunning(NOW);
        step.markCompleted(null, output, NOW, outputs);
        when(steps.findLastSteps(List.of(runId))).thenReturn(List.of(step));
    }

    private WorkflowRun run(UUID ofWorkflow, String input, boolean completed) {
        WorkflowRun run = new WorkflowRun(runId, ofWorkflow, owner, input, NOW);
        if (completed) {
            run.markCompleted(NOW);
        }
        return run;
    }

    private String ownKey(String name) {
        return "runs/" + runId + "/steps/1/" + name;
    }

    private static String file(String name, String bucket, String key) {
        return "{\"name\":\"" + name + "\",\"bucket\":\"" + bucket + "\",\"objectKey\":\"" + key
                + "\",\"mime\":\"image/png\",\"bytes\":1}";
    }
}
