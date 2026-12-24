package com.flowcortex.billing.vietqr;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * An order as its member sees it; {@code serverTime} lets a screen count down without its own clock.
 * {@code packageId} is null and {@code plan} is set for a plan order.
 */
record TopupOrderResponse(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED, nullable = true) String packageId,
        @Schema(requiredMode = REQUIRED) String description,
        @Schema(requiredMode = REQUIRED) long amount,
        @Schema(requiredMode = REQUIRED) long credits,
        @Schema(requiredMode = REQUIRED) String status,
        @Schema(requiredMode = REQUIRED) Instant serverTime,
        @Schema(requiredMode = REQUIRED) Instant expiresAt,
        @Schema(nullable = true) Instant paidAt,
        @Schema(requiredMode = REQUIRED) boolean late,
        @Schema(requiredMode = REQUIRED) String transferCode,
        @Schema(requiredMode = REQUIRED) String bankName,
        @Schema(requiredMode = REQUIRED) String accountNumber,
        @Schema(requiredMode = REQUIRED) String accountName,
        @Schema(requiredMode = REQUIRED) String qrDataUrl,
        @Schema(requiredMode = REQUIRED) boolean hasNotice,
        @Schema(nullable = true) Mismatch mismatch,
        @Schema(requiredMode = REQUIRED, allowableValues = {"plan_purchase", "topup"}) String kind,
        @Schema(requiredMode = REQUIRED, types = {"object", "null"}) OrderPlan plan) {

    /**
     * The plan a plan order buys. {@code outcome} is {@code held} when the money arrived but the plan no longer
     * fits, {@code scheduled} while its period waits for the running one to end, {@code active} once the period
     * started, else {@code waiting}; {@code endsAt} is the end of that period, null while there is none, and
     * {@code startsAt} is its start while {@code scheduled}, else null.
     */
    record OrderPlan(
            @Schema(requiredMode = REQUIRED) String planId,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String nameEn,
            @Schema(requiredMode = REQUIRED, allowableValues = {"waiting", "active", "held", "scheduled"})
            String outcome,
            @Schema(requiredMode = REQUIRED, nullable = true) Instant endsAt,
            @Schema(requiredMode = REQUIRED, nullable = true) Instant startsAt) {
    }

    /** The amount of the newest notice refused for its amount, beside what the order asks for. */
    record Mismatch(
            @Schema(requiredMode = REQUIRED) long receivedVnd,
            @Schema(requiredMode = REQUIRED) long expectedVnd) {
    }
}
