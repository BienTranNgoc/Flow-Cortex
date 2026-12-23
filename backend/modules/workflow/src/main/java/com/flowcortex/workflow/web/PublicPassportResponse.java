package com.flowcortex.workflow.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowcortex.workflow.application.PassportLines;
import com.flowcortex.workflow.application.VideoPassports.OpenPassport;
import com.flowcortex.workflow.application.VideoPassports.PassportSnapshot;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;

/**
 * What a visitor may read, copied field by field so nothing else that is stored can reach them. {@code lines} is
 * absent while the owner hides them; {@code shortened} is {@code null} when the run did not record it.
 */
record PublicPassportResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) int total,
        @Schema(requiredMode = RequiredMode.REQUIRED) int kept,
        @Schema(requiredMode = RequiredMode.REQUIRED) int edited,
        @Schema(requiredMode = RequiredMode.REQUIRED, types = {"integer", "null"}, format = "int32") Integer shortened,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"female", "male"}) String voice,
        @Schema(requiredMode = RequiredMode.REQUIRED) long durationMs,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant exportedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED) PassportFileResponse file,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean linesPublic,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<PassportLineResponse> lines) {

    /** The original export: SHA-256 in lowercase hex and size. */
    record PassportFileResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String sha256,
            @Schema(requiredMode = RequiredMode.REQUIRED) long bytes) {
    }

    /** {@code voiced} is the text spoken instead of {@code approved}, only on a {@code shortened} line. */
    record PassportLineResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) int index,
            @Schema(requiredMode = RequiredMode.REQUIRED) long startMs,
            @Schema(requiredMode = RequiredMode.REQUIRED) long endMs,
            @Schema(requiredMode = RequiredMode.REQUIRED) String zh,
            @Schema(requiredMode = RequiredMode.REQUIRED) String draft,
            @Schema(requiredMode = RequiredMode.REQUIRED) String approved,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String voiced,
            @Schema(requiredMode = RequiredMode.REQUIRED) @JsonProperty("class") PassportLines.Origin origin) {

        private static PassportLineResponse from(PassportLines.Line line) {
            return new PassportLineResponse(line.index(), line.startMs(), line.endMs(), line.zh(), line.draft(),
                    line.approved(), line.voiced(), line.origin());
        }
    }

    static PublicPassportResponse from(OpenPassport passport) {
        PassportSnapshot snapshot = passport.snapshot();
        PassportLines script = snapshot.script();
        return new PublicPassportResponse(script.total(), script.kept(), script.edited(), script.shortened(),
                snapshot.voice(), snapshot.durationMs(), snapshot.exportedAt(),
                new PassportFileResponse(passport.sha256(), passport.bytes()), passport.showLines(),
                passport.showLines() ? script.lines().stream().map(PassportLineResponse::from).toList() : null);
    }
}
