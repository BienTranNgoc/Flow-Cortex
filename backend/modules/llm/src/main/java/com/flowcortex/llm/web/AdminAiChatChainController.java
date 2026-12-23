package com.flowcortex.llm.web;

import com.flowcortex.llm.catalog.ChatChainService;
import com.flowcortex.llm.catalog.ChatChainService.ChatChainView;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.audit.AdminAudit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/admin/ai/chat-chain} — the models the member chat asks, in order. */
@RestController
@RequestMapping("/api/v1/admin/ai/chat-chain")
class AdminAiChatChainController {

    private static final int MAX_MODELS = 5;
    private static final int MAX_MODEL_KEY = 128;

    private final ChatChainService chains;

    AdminAiChatChainController(ChatChainService chains) {
        this.chains = chains;
    }

    @Schema(name = "ReplaceChatChainRequest")
    record ReplaceChatChainRequest(
            @NotNull @Size(max = MAX_MODELS) List<@NotBlank @Size(max = MAX_MODEL_KEY) String> models) {
    }

    @Operation(operationId = "getAdminAiChatChain")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @RequirePermission(Permission.AI_MODEL_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ChatChainView get() {
        return chains.view();
    }

    @Operation(operationId = "replaceAdminAiChatChain")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "validation-failed (errors)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "chat_chain.update", resourceParam = "slot", capture = {"models"})
    @RequirePermission(Permission.AI_MODEL_UPDATE)
    @PutMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ChatChainView replace(@Valid @RequestBody ReplaceChatChainRequest body) {
        return chains.replace(body.models());
    }
}
