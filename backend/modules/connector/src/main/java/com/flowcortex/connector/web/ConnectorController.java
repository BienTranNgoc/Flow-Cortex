package com.flowcortex.connector.web;

import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.application.ConnectorDirectory.Entry;
import com.flowcortex.connector.application.ConnectorListing.Item;
import com.flowcortex.connector.application.ConnectorOverviewService;
import com.flowcortex.connector.application.google.GoogleConnectorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/connectors} — routes that are the same for every provider. */
@RestController
@RequestMapping("/api/v1/connectors")
class ConnectorController {

    private static final String GOOGLE = "google";

    /** A missing value, or one that is not a JSON boolean, is a 400 before the controller runs. */
    record UsageRequest(@NotNull Boolean usageEnabled) {
    }

    private final ConnectorCredentials credentials;
    private final ConnectorOverviewService overview;
    private final GoogleConnectorService google;
    private final ConnectorMember member;

    ConnectorController(ConnectorCredentials credentials, ConnectorOverviewService overview,
            GoogleConnectorService google, ConnectorMember member) {
        this.credentials = credentials;
        this.overview = overview;
        this.google = google;
        this.member = member;
    }

    @Operation(operationId = "listConnectorDirectory")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "403", description = "Member is suspended (SUSPENDED)", content = @Content(
            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/directory")
    List<Entry> listConnectorDirectory(@AuthenticationPrincipal Jwt jwt) {
        member.id(jwt);
        return overview.directory();
    }

    /** Answers with a provider's switch off and with usage off; carries no token or metadata beyond the account. */
    @Operation(operationId = "listConnectors")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "403", description = "Member is suspended (SUSPENDED)", content = @Content(
            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping
    List<Item> listConnectors(@AuthenticationPrincipal Jwt jwt) {
        return overview.list(member.id(jwt));
    }

    @Operation(operationId = "setConnectorUsage")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "usageEnabled missing or not a boolean", content = @Content(
            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Member is suspended (SUSPENDED)", content = @Content(
            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No active connection of a known kind (NOT_CONNECTED)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Connector switched off (TURNED_OFF)", content = @Content(
            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @PatchMapping("/{provider}")
    Item setConnectorUsage(@AuthenticationPrincipal Jwt jwt, @PathVariable String provider,
            @Valid @RequestBody UsageRequest request) {
        return overview.setUsage(member.id(jwt), provider, request.usageEnabled());
    }

    /**
     * Works with usage off and with a connector switch off: a member can always remove their own secret. Google's
     * grant is revoked at Google first; that step never fails the delete.
     */
    @Operation(operationId = "disconnectConnector")
    @DeleteMapping("/{provider}")
    ResponseEntity<Void> disconnect(@AuthenticationPrincipal Jwt jwt, @PathVariable String provider) {
        UUID memberId = member.id(jwt);
        if (!ConnectorCredentials.PROVIDER_PATTERN.matcher(provider).matches()) {
            throw ConnectorException.of(Reason.NOT_CONNECTED);
        }
        if (GOOGLE.equals(provider)) {
            google.revokeBeforeDisconnect(memberId);
        }
        if (!credentials.disconnect(memberId, provider)) {
            throw ConnectorException.of(Reason.NOT_CONNECTED);
        }
        return ResponseEntity.noContent().build();
    }
}
