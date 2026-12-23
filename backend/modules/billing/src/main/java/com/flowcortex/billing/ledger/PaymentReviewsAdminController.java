package com.flowcortex.billing.ledger;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.PageView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The payments a person must look at. Reading changes nothing. */
@RestController
@RequestMapping("/api/v1/admin/payment-reviews")
class PaymentReviewsAdminController {

    private static final int MAX_PAGE = 100_000;
    private static final int MAX_PAGE_SIZE = 100;

    private final PaymentReviewRepository reviews;

    PaymentReviewsAdminController(PaymentReviewRepository reviews) {
        this.reviews = reviews;
    }

    /** {@code status} is the payment's now; {@code statedAmountVnd} is what the provider's message said. */
    @Schema(name = "PaymentReviewView")
    record PaymentReviewView(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"paid_after_close", "partial_refund",
                "refund_before_payment", "plan_not_applicable"}) String reason,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID transactionId,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID userId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String orderRef,
            @Schema(requiredMode = RequiredMode.REQUIRED) String description,
            @Schema(requiredMode = RequiredMode.REQUIRED) long amountVnd,
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"pending", "succeeded", "failed",
                "expired", "partially_refunded", "refunded", "disputed"}) String status,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Long credits,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) String resultCode,
            @Schema(requiredMode = RequiredMode.REQUIRED, nullable = true) Long statedAmountVnd,
            @Schema(requiredMode = RequiredMode.REQUIRED) String evidenceRef,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {

        static PaymentReviewView from(PaymentReviewRepository.Row row) {
            return new PaymentReviewView(row.id(), row.reason(), row.transactionId(), row.userId(), row.orderRef(),
                    row.description(), row.amountVnd(), row.status(), row.credits(), row.resultCode(),
                    row.statedAmountVnd(), row.evidenceRef(), row.createdAt());
        }
    }

    @Operation(operationId = "listPaymentReviews", summary = "List the payments that wait for a person",
            description = "Newest first: money that arrived for a closed order, partial refunds, and refunds that"
                    + " arrived before their payment. No credit was changed for any of them.")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "validation-failed (errors.page, errors.size)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "forbidden (needs payment.review.view)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @RequirePermission(Permission.PAYMENT_REVIEW_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    PageView<PaymentReviewView> list(@RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return new PageView<>(reviews.page(page, size), page, size, reviews.count()).map(PaymentReviewView::from);
    }
}
