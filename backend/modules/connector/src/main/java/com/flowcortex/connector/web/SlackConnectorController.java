package com.flowcortex.connector.web;

import com.flowcortex.connector.application.slack.SlackConnectorService;
import com.flowcortex.connector.application.slack.SlackConnectorService.SlackConnection;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/connectors/slack} — a member's own Slack incoming webhook. No response carries its address. */
@RestController
@RequestMapping("/api/v1/connectors/slack")
class SlackConnectorController {

    /** The webhook address is write-only: it never appears in a response, nor in this record's text form. */
    record SlackConnectRequest(@NotBlank @Size(max = 300) String webhookUrl, @Size(max = 80) String label) {

        @Override
        public String toString() {
            return "SlackConnectRequest[]";
        }
    }

    private final SlackConnectorService slack;
    private final ConnectorMember member;

    SlackConnectorController(SlackConnectorService slack, ConnectorMember member) {
        this.slack = slack;
        this.member = member;
    }

    @Operation(operationId = "connectSlack")
    @PostMapping("/connect")
    SlackConnection connect(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SlackConnectRequest request) {
        return slack.connect(member.id(jwt), request.webhookUrl(), request.label());
    }
}
