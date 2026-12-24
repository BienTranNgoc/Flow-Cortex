package com.flowcortex.cvcheck.web;

import com.flowcortex.cvcheck.api.CvCheckRunRecorder;
import com.flowcortex.cvcheck.api.CvCheckRunRecorder.RecordedCheck;
import com.flowcortex.cvcheck.application.CvCheckProblem;
import com.flowcortex.cvcheck.application.CvDocumentContent;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSuggestionState;
import com.flowcortex.cvcheck.application.CvDocumentService;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentSummary;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentView;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvVersionSummary;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvVersionView;
import com.flowcortex.cvcheck.application.CvValidityGate;
import com.flowcortex.cvcheck.application.PdfTextExtractor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Every call takes from the studio's own per-minute budget; every call but deletion needs the {@code cvStudio}
 * switch. None depends on the CV check switch, quota or credits.
 */
@RestController
@RequestMapping("/api/v1/cv-check/documents")
class CvDocumentController {

    private final CvDocumentService documents;
    private final CvCheckRunRecorder runs;

    CvDocumentController(CvDocumentService documents, CvCheckRunRecorder runs) {
        this.documents = documents;
        this.runs = runs;
    }

    @Autowired
    CvDocumentController(CvDocumentService documents, ObjectProvider<CvCheckRunRecorder> runs) {
        this(documents, runs.getIfAvailable());
    }

    record OpenCvDocumentForm(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID runId,
            @Schema(type = "string", format = "binary") String cvFile,
            String cvText) {
    }

    record SaveCvDocumentRequest(
            @Schema(requiredMode = RequiredMode.REQUIRED) Integer revision,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CvSection> sections,
            List<CvSuggestionState> states,
            @Schema(allowableValues = {"BEFORE_APPLY_ALL", "BEFORE_OVERWRITE"}) String keepVersion) {
    }

    record RestoreCvVersionRequest(@Schema(requiredMode = RequiredMode.REQUIRED) Integer revision) {
    }

    @Operation(operationId = "openCvDocument",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = OpenCvDocumentForm.class))))
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CvDocumentView.class)))
    @ApiResponse(responseCode = "201", description = "Created", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CvDocumentView.class)))
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CvDocumentView> open(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(hidden = true) @RequestParam("runId") UUID runId,
            @Parameter(hidden = true) @RequestParam(value = "cvFile", required = false) MultipartFile cvFile,
            @Parameter(hidden = true) @RequestParam(value = "cvText", required = false) String cvText) {
        UUID userId = admit(jwt);
        CvDocumentView existing = documents.findByRun(userId, runId).orElse(null);
        if (existing != null) {
            return ResponseEntity.ok(existing);
        }
        RecordedCheck check = runs == null ? null : runs.findCompletedReport(runId, userId).orElse(null);
        if (check == null) {
            throw CvCheckProblem.runNotFound();
        }
        CvDocumentService.Opened opened =
                documents.open(userId, runId, check.title(), check.reportJson(), cvText(cvFile, cvText));
        return ResponseEntity.status(opened.created() ? HttpStatus.CREATED : HttpStatus.OK).body(opened.document());
    }

    @Operation(operationId = "listCvDocuments")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    List<CvDocumentSummary> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(value = "runId", required = false) UUID runId) {
        return documents.list(admit(jwt), runId);
    }

    @Operation(operationId = "getCvDocument")
    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    CvDocumentView read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return documents.read(admit(jwt), id);
    }

    @Operation(operationId = "saveCvDocument")
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CvDocumentView save(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody SaveCvDocumentRequest request) {
        return documents.save(admit(jwt), id, request.revision(), request.sections(), request.states(),
                request.keepVersion());
    }

    @Operation(operationId = "deleteCvDocument")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        documents.delete(member(jwt), id);
    }

    @Operation(operationId = "deleteAllCvDocuments")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAll(@AuthenticationPrincipal Jwt jwt) {
        documents.deleteAll(member(jwt));
    }

    @Operation(operationId = "listCvDocumentVersions")
    @GetMapping(value = "/{id}/versions", produces = MediaType.APPLICATION_JSON_VALUE)
    List<CvVersionSummary> versions(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return documents.versions(admit(jwt), id);
    }

    @Operation(operationId = "keepCvDocumentVersion")
    @PostMapping(value = "/{id}/versions", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CvVersionSummary keepVersion(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestBody CvDocumentContent content) {
        return documents.keepConflict(admit(jwt), id, content.sections(), content.states());
    }

    @Operation(operationId = "getCvDocumentVersion")
    @GetMapping(value = "/{id}/versions/{versionId}", produces = MediaType.APPLICATION_JSON_VALUE)
    CvVersionView version(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable long versionId) {
        return documents.version(admit(jwt), id, versionId);
    }

    @Operation(operationId = "restoreCvDocumentVersion")
    @PostMapping(value = "/{id}/versions/{versionId}/restore", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CvDocumentView restore(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable long versionId,
            @RequestBody RestoreCvVersionRequest request) {
        return documents.restore(admit(jwt), id, versionId, request.revision());
    }

    private UUID admit(Jwt jwt) {
        documents.requireEnabled();
        return member(jwt);
    }

    private UUID member(Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getSubject());
        documents.acquireMinute(userId);
        return userId;
    }

    /** The whole text of the sent CV, never cut. */
    private static String cvText(MultipartFile cvFile, String pasted) {
        String text;
        int pageCount = 0;
        if (cvFile != null && !cvFile.isEmpty()) {
            try {
                PdfTextExtractor.ExtractedPdf extracted = PdfTextExtractor.extractWithMeta(cvFile.getBytes());
                text = extracted.text();
                pageCount = extracted.pageCount();
            } catch (IOException e) {
                throw CvCheckProblem.fileInvalid();
            }
        } else if (pasted != null) {
            text = pasted;
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "cvFile or cvText must be provided");
        }
        // An over-long PDF comes back without text, so its page count is judged before the text.
        if (pageCount > CvValidityGate.MAX_PAGES) {
            throw CvCheckProblem.notACv();
        }
        text = CvDocumentService.clean(text);
        if (text.isEmpty()) {
            throw CvCheckProblem.noText();
        }
        if (text.length() > CvDocumentService.MAX_CV_CHARS) {
            throw CvCheckProblem.tooLong();
        }
        if (!CvValidityGate.looksLikeCv(text, pageCount)) {
            throw CvCheckProblem.notACv();
        }
        return text;
    }
}
