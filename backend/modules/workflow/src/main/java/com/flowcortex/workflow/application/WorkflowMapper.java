package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.AdminRunDetailView;
import com.flowcortex.workflow.api.AdminRunStepView;
import com.flowcortex.workflow.api.AdminRunView;
import com.flowcortex.workflow.api.MediaJobView;
import com.flowcortex.workflow.api.RunFeedbackView;
import com.flowcortex.workflow.api.RunInsightView;
import com.flowcortex.workflow.api.RunStepChildView;
import com.flowcortex.workflow.api.RunStepOutputView;
import com.flowcortex.workflow.api.RunStepVendorWaitView;
import com.flowcortex.workflow.api.RunStepView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowStepView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Entity -> {@code api} view mapping, mirroring {@code AppUserMapper}'s role in {@code :modules:user}. */
public final class WorkflowMapper {

    /** Reads each stored output; the run view shows only name, mime and bytes of it. */
    private static final ObjectMapper OUTPUTS_READER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private WorkflowMapper() {
    }

    /** {@code snapshotsRunInputs} tells whether a step type takes the run's uploaded files, as run start asks it. */
    static WorkflowView toWorkflowView(Workflow workflow, List<WorkflowStep> steps, Predicate<String> isRemoteType,
            Predicate<String> isAvailableType, Predicate<String> snapshotsRunInputs) {
        return toWorkflowView(workflow, steps, isRemoteType, isAvailableType, snapshotsRunInputs, null, null);
    }

    static WorkflowView toWorkflowView(Workflow workflow, List<WorkflowStep> steps, Predicate<String> isRemoteType,
            Predicate<String> isAvailableType, Predicate<String> snapshotsRunInputs, UUID publishedVersionId,
            Integer servedVersion) {
        return toWorkflowView(workflow, steps, isRemoteType, isAvailableType, snapshotsRunInputs, publishedVersionId,
                servedVersion, false);
    }

    /** {@code bookmarked} is whether the viewer saved the workflow; the builders that do not know it pass false. */
    static WorkflowView toWorkflowView(Workflow workflow, List<WorkflowStep> steps, Predicate<String> isRemoteType,
            Predicate<String> isAvailableType, Predicate<String> snapshotsRunInputs, UUID publishedVersionId,
            Integer servedVersion, boolean bookmarked) {
        return new WorkflowView(workflow.getId(), workflow.getOwnerId(), workflow.getName(), workflow.getVisibility(),
                workflow.getCreatedAt(), workflow.getUpdatedAt(),
                steps.stream().map(step -> toStepView(step, isRemoteType)).toList(),
                steps.stream().map(WorkflowStep::getType).allMatch(isAvailableType),
                wire(workflow.getStatus().name()), publishedVersionId, servedVersion, workflow.isAllowFork(),
                workflow.getForkCount(), workflow.getForkedFromId(), startInput(steps, snapshotsRunInputs),
                workflow.isGenerateInsight(), bookmarked, null, InputForm.read(workflow.getInputForm()));
    }

    private static String startInput(List<WorkflowStep> steps, Predicate<String> snapshotsRunInputs) {
        if (steps.isEmpty()) {
            return "text";
        }
        WorkflowStep first = steps.getFirst();
        if (takesLink(first)) {
            return "link";
        }
        if ("ingest_image".equals(first.getType())) {
            return "image";
        }
        if (DocumentReadStepExecutor.TYPE.equals(first.getType())) {
            return "document";
        }
        return snapshotsRunInputs.test(first.getType()) ? "upload" : "text";
    }

    /**
     * Whether the run's own input is the link: step 1 downloads one, its config carries none and it does not read
     * one from the data store.
     */
    static boolean takesLink(WorkflowStep step) {
        return FetchVideoConfig.TYPE.equals(step.getType()) && FetchVideoConfig.configUrl(step.getConfig()).isEmpty()
                && DataStoreReferences.keyOf(step.getInputRef()).isEmpty();
    }

    /** The same view with every step reduced to what a reader who does not own the workflow may see. */
    static WorkflowView withoutStepContent(WorkflowView view) {
        return withoutStepContent(view, null);
    }

    /** As above, carrying the estimate priced from the full steps, which the stripped steps could not reproduce. */
    static WorkflowView withoutStepContent(WorkflowView view, Long pricedBeforeStripping) {
        return new WorkflowView(view.id(), view.ownerId(), view.name(), view.visibility(), view.createdAt(),
                view.updatedAt(),
                view.steps().stream()
                        .map(step -> new WorkflowStepView(step.id(), step.stepOrder(), step.name(), step.type(),
                                step.mode(), null, null))
                        .toList(),
                view.available(), view.status(), view.publishedVersionId(), view.servedVersion(), view.allowFork(),
                view.forkCount(), view.forkedFromId(), view.startInput(), view.generateInsight(), view.bookmarked(),
                pricedBeforeStripping, view.inputFields());
    }

    static WorkflowStepView toStepView(WorkflowStep step, Predicate<String> isRemoteType) {
        return new WorkflowStepView(step.getId(), step.getStepOrder(), step.getName(), step.getType(),
                mode(step.getType(), isRemoteType), step.getInputRef(), step.getConfig());
    }

    static String mode(String type, Predicate<String> isRemoteType) {
        return isRemoteType.test(type) ? "remote" : "inline";
    }

    /**
     * A remote step's input is a reference to where its object is stored, which never leaves the
     * server; it is shown as {@code null}. The run's own input is shown: when the first step is
     * remote it is only the cleaned name of the uploaded file. A step offers only the outputs stored
     * in a bucket {@code isDownloadable} accepts. {@code children} are the items of the run's iterate steps in
     * the attempt each step is in now; each step shows those whose parent it is, in the order given. {@code facts}
     * (from {@link RunViewFactsFactory#of} over the same {@code steps}) say which steps are editable and at which
     * revision, and whether an insight is pending.
     */
    public static RunView toRunView(WorkflowRun run, List<RunStep> steps, List<RunStep> children,
            Predicate<String> isRemoteType, Predicate<String> isDownloadable, RunViewFacts facts) {
        Map<UUID, List<RunStep>> itemsByParent = children.stream()
                .collect(Collectors.groupingBy(RunStep::getParentStepId, LinkedHashMap::new, Collectors.toList()));
        return new RunView(run.getId(), run.getWorkflowId(), run.getOwnerId(), wire(run.getStatus().name()),
                run.getInput(), run.getErrorMessage(), run.getStartedAt(),
                run.getFinishedAt(),
                steps.stream()
                        .map(step -> toRunStepView(step, itemsByParent.getOrDefault(step.getId(), List.of()),
                                isRemoteType, isDownloadable, facts.step(step.getId())))
                        .toList(),
                feedback(run), insight(run), facts.insightPending());
    }

    private static RunFeedbackView feedback(WorkflowRun run) {
        if (run.getFeedbackVerdict() == null) {
            return null;
        }
        return new RunFeedbackView(run.getFeedbackVerdict(), run.getFeedbackIssue(), run.getFeedbackDetail(),
                run.getFeedbackAt());
    }

    private static RunInsightView insight(WorkflowRun run) {
        return InsightAnswer.parse(run.getInsight())
                .map(answer -> new RunInsightView(answer.headline(), answer.highlights()))
                .orElse(null);
    }

    private static RunStepView toRunStepView(RunStep step, List<RunStep> children, Predicate<String> isRemoteType,
            Predicate<String> isDownloadable, RunViewFacts.StepEdit edit) {
        Short percent = step.getProgressPercent();
        return new RunStepView(step.getId(), step.getStepOrder(), step.getType(), wire(step.getStatus().name()),
                isRemoteType.test(step.getType()) ? null : step.getInput(), step.getOutput(), step.getErrorMessage(),
                step.getStartedAt(), step.getFinishedAt(), percent == null ? null : percent.intValue(),
                step.getAttempt(), step.getErrorCode(), step.getDeliveryCount(), step.getPickedUpAt(),
                outputs(step, isDownloadable), mode(step.getType(), isRemoteType),
                children.stream().map(child -> toRunStepChildView(child, isDownloadable)).toList(),
                step.getStatus() == RunStepStatus.ERROR ? StepFailureTaxonomy.recordFor(step.getErrorCode()) : null,
                edit.editable(), edit.fields(), step.getEditedOutput(), step.getEditedAt(), step.getEditDiffPct(),
                edit.revision(), vendorWait(step));
    }

    /** Only a running step is waiting; what a finished step once reported is no longer true. */
    private static RunStepVendorWaitView vendorWait(RunStep step) {
        if (step.getStatus() != RunStepStatus.RUNNING || step.getVendorWaitPhase() == null) {
            return null;
        }
        return new RunStepVendorWaitView(step.getVendorWaitPhase(), step.getVendorWaitQueuePosition(),
                step.getVendorWaitEtaMinSeconds(), step.getVendorWaitEtaMaxSeconds(),
                step.getVendorWaitReportedAt());
    }

    private static RunStepChildView toRunStepChildView(RunStep child, Predicate<String> isDownloadable) {
        return new RunStepChildView(child.getId(), child.getItemIndex(), wire(child.getStatus().name()),
                child.getOutput(), child.getErrorCode(), child.getErrorMessage(), child.getAttempt(),
                child.getStartedAt(), child.getFinishedAt(), outputs(child, isDownloadable));
    }

    static AdminRunView toAdminRunView(WorkflowRun run, String workflowName, String ownerEmail,
            Long creditsCharged) {
        return new AdminRunView(run.getId(), run.getWorkflowId(), workflowName, run.getOwnerId(), ownerEmail,
                wire(run.getStatus().name()), run.getErrorMessage(), run.getStartedAt(), run.getFinishedAt(),
                creditsCharged);
    }

    static AdminRunDetailView toAdminRunDetailView(WorkflowRun run, String workflowName, String ownerEmail,
            Long creditsCharged, List<RunStep> steps, Predicate<String> isRemoteType) {
        return new AdminRunDetailView(run.getId(), run.getWorkflowId(), workflowName, run.getOwnerId(), ownerEmail,
                wire(run.getStatus().name()), run.getErrorMessage(), run.getStartedAt(), run.getFinishedAt(),
                creditsCharged, steps.stream().map(step -> toAdminRunStepView(step, isRemoteType)).toList());
    }

    private static AdminRunStepView toAdminRunStepView(RunStep step, Predicate<String> isRemoteType) {
        Short percent = step.getProgressPercent();
        return new AdminRunStepView(step.getStepOrder(), step.getType(), mode(step.getType(), isRemoteType),
                wire(step.getStatus().name()), step.getAttempt(), step.getDeliveryCount(),
                percent == null ? null : percent.intValue(), step.getErrorCode(), step.getErrorMessage(),
                step.getPickedUpAt(), step.getStartedAt(), step.getFinishedAt());
    }

    static MediaJobView toMediaJobView(RunStep step) {
        Short percent = step.getProgressPercent();
        return new MediaJobView(step.getId(), step.getRunId(), step.getStepOrder(), step.getType(),
                wire(step.getStatus().name()), step.getAttempt(), step.getDeliveryCount(), step.getPickedUpAt(),
                step.getQueueDeadline(), step.getLeaseUntil(), step.getRunDeadline(),
                percent == null ? null : percent.intValue(), step.getErrorCode(), step.getErrorMessage(),
                step.getStartedAt(), step.getFinishedAt());
    }

    private static List<RunStepOutputView> outputs(RunStep step, Predicate<String> isDownloadable) {
        return downloadableOutputs(step, isDownloadable).stream()
                .map(output -> new RunStepOutputView(output.name(), output.mime(), output.bytes()))
                .toList();
    }

    /** The outputs recorded on a step that sit in a bucket {@code isDownloadable} accepts. */
    static List<StoredOutput> downloadableOutputs(RunStep step, Predicate<String> isDownloadable) {
        if (step.getOutputs() == null) {
            return List.of();
        }
        try {
            return Arrays.stream(OUTPUTS_READER.readValue(step.getOutputs(), StoredOutput[].class))
                    .filter(output -> isDownloadable.test(output.bucket()))
                    .toList();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("run_step " + step.getId() + " holds outputs that are not an output list", e);
        }
    }

    /** A recorded output; the bucket decides whether it is offered. */
    record StoredOutput(String name, String bucket, String objectKey, String mime, long bytes) {
    }

    /** run/run_step status is wire-visible lowercase (running/completed/error/pending). */
    private static String wire(String enumName) {
        return enumName.toLowerCase(Locale.ROOT);
    }
}
