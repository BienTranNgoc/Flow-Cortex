package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.WorkflowShowcases;
import com.flowcortex.workflow.application.WorkflowShowcases.Sample;
import com.flowcortex.workflow.application.WorkflowShowcases.SamplePreview;
import com.flowcortex.workflow.application.WorkflowShowcases.Showcase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A workflow's cover image and pinned sample result: read by whoever can read the workflow, changed by its owner.
 * {@code /showcases} is a literal segment, so it wins over {@code /{id}}.
 */
@RestController
@RequestMapping("/api/v1/workflows")
class WorkflowShowcaseController {

    private static final int MAX_IDS = 50;

    private final WorkflowShowcases showcases;
    private final CurrentUserResolver currentUserResolver;

    WorkflowShowcaseController(WorkflowShowcases showcases, CurrentUserResolver currentUserResolver) {
        this.showcases = showcases;
        this.currentUserResolver = currentUserResolver;
    }

    @Operation(operationId = "listWorkflowShowcases", description = "A workflow without a cover or a sample, or that "
            + "the caller cannot read, is absent. Sample texts are cut for a card.")
    @GetMapping(value = "/showcases", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<List<ShowcaseResponse>> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam @Size(min = 1, max = MAX_IDS) List<UUID> ids) {
        return ResponseEntity.ok(showcases.forCards(currentUserResolver.require(jwt), ids).stream()
                .map(ShowcaseResponse::from).toList());
    }

    @Operation(operationId = "getWorkflowShowcase")
    @GetMapping(value = "/{id}/showcase", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ShowcaseResponse> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.ok(ShowcaseResponse.from(showcases.one(currentUserResolver.require(jwt), id)));
    }

    @Operation(operationId = "setWorkflowCover")
    @PutMapping(value = "/{id}/cover", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ShowcaseResponse> setCover(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @Valid @RequestBody CoverRequest request) {
        return ResponseEntity.ok(ShowcaseResponse.from(
                showcases.setCover(currentUserResolver.require(jwt), id, request.assetId())));
    }

    @Operation(operationId = "removeWorkflowCover")
    @DeleteMapping(value = "/{id}/cover", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ShowcaseResponse> removeCover(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.ok(ShowcaseResponse.from(
                showcases.setCover(currentUserResolver.require(jwt), id, null)));
    }

    @Operation(operationId = "previewWorkflowSample", description = "What viewers would see if the owner pinned this "
            + "run; its contentHash confirms the pin.")
    @GetMapping(value = "/{id}/sample/preview", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SamplePreviewResponse> previewSample(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID runId) {
        SamplePreview preview = showcases.previewSample(currentUserResolver.require(jwt), id, runId);
        return ResponseEntity.ok(new SamplePreviewResponse(preview.contentHash(),
                WorkflowSample.from(preview.sample())));
    }

    @Operation(operationId = "pinWorkflowSample", description = "409 when the result is no longer the previewed one.")
    @PutMapping(value = "/{id}/sample", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ShowcaseResponse> pinSample(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @Valid @RequestBody SampleRequest request) {
        return ResponseEntity.ok(ShowcaseResponse.from(showcases.pinSample(currentUserResolver.require(jwt), id,
                request.runId(), request.contentHash())));
    }

    @Operation(operationId = "unpinWorkflowSample")
    @DeleteMapping(value = "/{id}/sample", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ShowcaseResponse> unpinSample(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return ResponseEntity.ok(ShowcaseResponse.from(
                showcases.unpinSample(currentUserResolver.require(jwt), id)));
    }

    record CoverRequest(@NotNull UUID assetId) {
    }

    /** {@code contentHash} is the one of the preview the owner saw and confirmed. */
    record SampleRequest(@NotNull UUID runId, @NotNull @Pattern(regexp = "[0-9a-f]{64}") String contentHash) {
    }

    record SamplePreviewResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String contentHash,
            @Schema(requiredMode = RequiredMode.REQUIRED) WorkflowSample sample) {
    }

    /** {@code coverAssetId} and the sample's {@code runId} are null for anyone but the owner. */
    record ShowcaseResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID workflowId,
            @Schema(nullable = true) String coverUrl,
            @Schema(nullable = true) UUID coverAssetId,
            WorkflowSample sample) {

        static ShowcaseResponse from(Showcase showcase) {
            return new ShowcaseResponse(showcase.workflowId(), showcase.coverUrl(), showcase.coverAssetId(),
                    showcase.sample() == null ? null : WorkflowSample.from(showcase.sample()));
        }
    }

    record WorkflowSample(
            @Schema(nullable = true) UUID runId,
            @Schema(nullable = true) String text,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<WorkflowSampleFile> files) {

        static WorkflowSample from(Sample sample) {
            return new WorkflowSample(sample.runId(), sample.text(), sample.files().stream()
                    .map(file -> new WorkflowSampleFile(file.name(), file.mime(), file.url())).toList());
        }
    }

    record WorkflowSampleFile(
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(nullable = true) String mime,
            @Schema(requiredMode = RequiredMode.REQUIRED) String url) {
    }
}
