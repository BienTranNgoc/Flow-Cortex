package com.flowcortex.chat.web;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.CardService;
import com.flowcortex.chat.cards.CardService.Confirmation;
import com.flowcortex.chat.cards.CardService.Edits;
import com.flowcortex.chat.cards.ProductFields;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.chat.cards.ScriptCardService;
import com.flowcortex.chat.web.ConversationController.MessageView;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/chat/conversations/{conversationId}/cards/{messageId}} — the click that starts a run, and what
 * the member does to a video script card.
 */
@RestController
@RequestMapping("/api/v1/chat/conversations/{conversationId}/cards/{messageId}")
class CardController {

    private final CardService cards;
    private final ScriptCardService scripts;
    private final ChatCaller caller;
    private final MessageViews views;

    CardController(CardService cards, ScriptCardService scripts, ChatCaller caller, MessageViews views) {
        this.cards = cards;
        this.scripts = scripts;
        this.caller = caller;
        this.views = views;
    }

    @Schema(name = "ChatScriptScene")
    record ScriptSceneEdit(String id, String narration, String source, UUID uploadId, String picture) {
    }

    @Schema(name = "ChatScriptSave")
    record ScriptSaveRequest(Integer revision, String title, String audio,
            @ArraySchema(maxItems = ScriptCard.MAX_PHOTOS) List<Attachment> photos,
            @ArraySchema(maxItems = ScriptCard.MAX_SCENES) List<ScriptSceneEdit> scenes) {
    }

    @Schema(name = "ChatCardParked")
    record ParkedRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Boolean parked) {
    }

    @Operation(operationId = "saveChatScript")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "chat-card-invalid (errors per refused field)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "chat-conversation-not-found or chat-message-not-found",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "chat-card-changed",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PutMapping(value = "/script", produces = MediaType.APPLICATION_JSON_VALUE)
    MessageView saveScript(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId,
            @PathVariable UUID messageId, @RequestBody ScriptSaveRequest body) {
        UUID owner = caller.require(jwt).id();
        List<ScriptCard.Scene> scenes = body.scenes() == null ? null : body.scenes().stream()
                .map(scene -> scene == null ? null : new ScriptCard.Scene(scene.id(), scene.narration(),
                        scene.source(), scene.uploadId(), scene.picture()))
                .toList();
        return views.view(scripts.save(owner, conversationId, messageId, new ScriptCardService.Save(
                body.revision(), body.title(), body.audio(), body.photos(), scenes)));
    }

    @Operation(operationId = "parkChatCard")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "chat-card-invalid (errors per refused field)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "chat-conversation-not-found or chat-message-not-found",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "chat-card-changed",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PutMapping(value = "/parked", produces = MediaType.APPLICATION_JSON_VALUE)
    MessageView park(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId,
            @PathVariable UUID messageId, @RequestBody ParkedRequest body) {
        UUID owner = caller.require(jwt).id();
        if (body.parked() == null) {
            throw ChatProblemException.cardInvalid(
                    Map.of("parked", new LocalizedMessage("chat.card.field.invalid")));
        }
        return views.view(scripts.park(owner, conversationId, messageId, body.parked()));
    }

    @Schema(name = "ChatScriptPriceRequest")
    record ScriptPriceRequest(Integer revision) {
    }

    @Schema(name = "ChatScriptPriceStep")
    record ScriptPriceStep(int order, String type, Long credits) {
    }

    @Schema(name = "ChatScriptPrice")
    record ScriptPriceView(int revision, long totalCredits, List<ScriptPriceStep> steps) {
    }

    @Operation(operationId = "priceChatScript")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "chat-card-invalid (errors per refused field)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "chat-conversation-not-found or chat-message-not-found",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "chat-card-changed",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "composed video is switched off",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/price", produces = MediaType.APPLICATION_JSON_VALUE)
    ScriptPriceView priceScript(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId,
            @PathVariable UUID messageId, @RequestBody ScriptPriceRequest body) {
        UUID owner = caller.require(jwt).id();
        WorkflowEstimateView price = scripts.price(owner, conversationId, messageId, body.revision());
        return new ScriptPriceView(body.revision(), price.totalCredits(), price.steps().stream()
                .map(line -> new ScriptPriceStep(line.stepOrder(), line.type(), line.credits())).toList());
    }

    @Schema(name = "ChatCardAdVideo")
    record AdVideoEdit(String productName, String description, String cta, String price, String promotion) {
    }

    /**
     * {@code adVideo}, when sent, carries all five product fields as the member left them;
     * {@code attachments}, when sent, replaces the card's images. A video script card needs {@code revision} and
     * {@code agreedCredits}, the total the member agreed to; other cards ignore both.
     */
    @Schema(name = "ChatCardConfirm")
    record ConfirmRequest(Boolean acknowledgeCost, AdVideoEdit adVideo,
            @ArraySchema(maxItems = SendInput.MAX_ATTACHMENTS) List<Attachment> attachments,
            Integer revision, Long agreedCredits) {
    }

    @Schema(name = "ChatCardConfirmed")
    record ConfirmedView(UUID runId, MessageView card) {
    }

    @Operation(operationId = "confirmChatCard")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "chat-card-invalid (errors per refused field)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "402", description = "INSUFFICIENT_CREDITS (balance, required, shortfall); "
            + "no run is started", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "chat-conversation-not-found or chat-message-not-found",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "chat-card-images-expired, chat-card-expired, "
            + "chat-card-changed or chat-card-estimate-changed (the new price is in the estimate member); no run is started",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/confirm", produces = MediaType.APPLICATION_JSON_VALUE)
    ConfirmedView confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId,
            @PathVariable UUID messageId, @RequestBody(required = false) ConfirmRequest body) {
        UUID owner = caller.require(jwt).id();
        ConfirmRequest request = body == null ? new ConfirmRequest(null, null, null, null, null) : body;
        AdVideoEdit edit = request.adVideo();
        ProductFields fields = edit == null ? null : new ProductFields(edit.productName(), edit.description(),
                edit.cta(), edit.price(), edit.promotion());
        Confirmation confirmation = cards.confirm(owner, conversationId, messageId,
                new Edits(Boolean.TRUE.equals(request.acknowledgeCost()), fields, request.attachments(),
                        request.revision(), request.agreedCredits()));
        return new ConfirmedView(confirmation.runId(), views.view(confirmation.card()));
    }
}
