package com.flowcortex.llm.web;

import com.flowcortex.credit.api.TextDirection;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.api.TextModelPrices;
import com.flowcortex.credit.api.TextPrice;
import com.flowcortex.credit.api.TextPrices;
import com.flowcortex.llm.api.ModelDescriptor;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.audit.AdminAudit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/admin/ai/text-prices} — the per-model, per-direction price of text tokens held on the rate
 * card. A change takes effect now; the earlier row stays as history.
 */
@RestController
@RequestMapping("/api/v1/admin/ai/text-prices")
class AdminAiTextPricesController {

    private final ModelDescriptors descriptors;
    private final TextPrices prices;

    AdminAiTextPricesController(ModelDescriptors descriptors, TextPrices prices) {
        this.descriptors = descriptors;
        this.prices = prices;
    }

    @Schema(name = "TextPrice")
    record TextPriceResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) BigDecimal creditsPerMillion,
            @Schema(requiredMode = RequiredMode.REQUIRED) BigDecimal markupPct,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant effectiveFrom) {

        static TextPriceResponse of(TextPrice price) {
            return price == null ? null : new TextPriceResponse(price.id(), price.creditsPerMillion(),
                    price.markupPct(), price.effectiveFrom());
        }
    }

    @Schema(name = "TextPriceModel")
    record TextPriceModelResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String modelKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) String providerKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) ModelDescriptor.Status status,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) TextPriceResponse in,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) TextPriceResponse out) {
    }

    @Schema(name = "TextPriceChange")
    record TextPriceChangeResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String modelKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) String direction,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) BigDecimal creditsPerMillion,
            @Schema(requiredMode = RequiredMode.REQUIRED) BigDecimal markupPct,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant effectiveFrom) {
    }

    @Schema(name = "ChangeTextPriceRequest")
    record ChangeTextPriceRequest(
            @NotBlank String modelKey,
            @NotBlank @Pattern(regexp = "^(in|out)$") String direction,
            @NotNull @DecimalMin("0") @Digits(integer = 8, fraction = 6) BigDecimal creditsPerMillion,
            @NotNull @DecimalMin("0") @Digits(integer = 4, fraction = 2) BigDecimal markupPct) {
    }

    @Operation(operationId = "listTextPrices")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @RequirePermission(Permission.AI_MODEL_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    List<TextPriceModelResponse> list() {
        List<ModelDescriptor> models = descriptors.all();
        List<TextModelPrices> priced = prices.pricesOf(
                models.stream().map(model -> new TextModel(model.providerKey(), model.id())).toList());
        return IntStream.range(0, models.size())
                .mapToObj(i -> new TextPriceModelResponse(models.get(i).id(), models.get(i).providerKey(),
                        models.get(i).status(), TextPriceResponse.of(priced.get(i).in()),
                        TextPriceResponse.of(priced.get(i).out())))
                .toList();
    }

    @Operation(operationId = "changeTextPrice")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "validation-failed (errors)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "text_price_conflict",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "text_price.update", resourceParam = "modelKey",
            capture = {"modelKey", "direction", "creditsPerMillion", "markupPct"})
    @RequirePermission(Permission.AI_MODEL_UPDATE)
    @PutMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    TextPriceChangeResponse change(@Valid @RequestBody ChangeTextPriceRequest body) {
        ModelDescriptor model = descriptors.describe(body.modelKey())
                .orElseThrow(AdminAiTextPricesController::unknownModel);
        TextDirection direction = TextDirection.fromWire(body.direction()).orElseThrow();
        TextPrice price = prices.change(new TextModel(model.providerKey(), model.id()), direction,
                body.creditsPerMillion(), body.markupPct());
        return new TextPriceChangeResponse(model.id(), direction.wire(), price.id(), price.creditsPerMillion(),
                price.markupPct(), price.effectiveFrom());
    }

    private static LlmProblemException unknownModel() {
        return new LlmProblemException(HttpStatus.BAD_REQUEST, "validation-failed",
                new LocalizedMessage("problem.validationFailed"))
                .withFieldErrors(Map.of("modelKey", new LocalizedMessage("llm.field.modelNotDescribed")));
    }
}
