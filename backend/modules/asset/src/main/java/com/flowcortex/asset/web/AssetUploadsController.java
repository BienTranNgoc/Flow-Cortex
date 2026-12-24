package com.flowcortex.asset.web;

import com.flowcortex.asset.application.AssetUploads;
import com.flowcortex.asset.application.SpaceAssetLibrary;
import com.flowcortex.asset.web.AssetCaller.Caller;
import com.flowcortex.asset.web.AssetResponses.AssetItemResponse;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.space.api.SpaceAction;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Uploading a file straight into the library: {@code POST /api/v1/assets/uploads} grants a presigned PUT, then
 * {@code POST /api/v1/assets} makes the sent file an asset. Identity and space come only from the token.
 */
@RestController
@RequestMapping("/api/v1/assets")
class AssetUploadsController {

    private final AssetCaller caller;
    private final AssetUploads uploads;
    private final SpaceAssetLibrary library;

    AssetUploadsController(AssetCaller caller, AssetUploads uploads, SpaceAssetLibrary library) {
        this.caller = caller;
        this.uploads = uploads;
        this.library = library;
    }

    @Operation(operationId = "requestAssetUpload")
    @PostMapping(value = "/uploads", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<AssetUploadResponse> requestUpload(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AssetUploadRequest request) {
        Caller who = caller.require(jwt, SpaceAction.ASSET_WRITE);
        UploadGrant grant = uploads.requestUpload(who.userId(), who.spaceId(), request.fileName(), request.size());
        return ResponseEntity.status(HttpStatus.CREATED).body(AssetUploadResponse.from(grant));
    }

    /** 201 with the new asset, or 200 with the asset an earlier save of the same upload made. */
    @Operation(operationId = "createAsset")
    @ApiResponse(responseCode = "201", description = "Created", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AssetItemResponse.class)))
    @ApiResponse(responseCode = "200", description = "OK", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AssetItemResponse.class)))
    @PostMapping(value = "", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AssetItemResponse> create(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AssetCreateRequest request) {
        Caller who = caller.require(jwt, SpaceAction.ASSET_WRITE);
        AssetUploads.Created created = uploads.create(who.userId(), who.spaceId(), request.uploadId(),
                request.fileName());
        AssetItemResponse item = AssetItemResponse.from(library.one(who.spaceId(), created.assetId().toString()));
        return ResponseEntity.status(created.existed() ? HttpStatus.OK : HttpStatus.CREATED).body(item);
    }

    /** {@code fileName} only picks the type; it is never stored. */
    record AssetUploadRequest(@NotBlank @Size(max = 255) String fileName, @NotNull Long size) {
    }

    /** PUT the file to {@code url} with exactly {@code headers} and no {@code Authorization} header. */
    record AssetUploadResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID uploadId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String url,
            @Schema(requiredMode = RequiredMode.REQUIRED) String method,
            @Schema(requiredMode = RequiredMode.REQUIRED) Map<String, String> headers,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant expiresAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) long maxBytes) {

        static AssetUploadResponse from(UploadGrant grant) {
            return new AssetUploadResponse(grant.uploadId(), grant.url(), grant.method(), grant.headers(),
                    grant.expiresAt(), grant.maxBytes());
        }
    }

    /** {@code fileName} becomes the title, without the extension of the file's type. */
    record AssetCreateRequest(@NotNull UUID uploadId, @NotBlank @Size(max = 255) String fileName) {
    }
}
