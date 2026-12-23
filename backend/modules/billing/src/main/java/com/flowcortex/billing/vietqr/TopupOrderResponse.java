package com.flowcortex.billing.vietqr;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** A top-up order as its member sees it; {@code serverTime} lets a screen count down without its own clock. */
record TopupOrderResponse(
        @Schema(requiredMode = REQUIRED) UUID id,
        @Schema(requiredMode = REQUIRED) String packageId,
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
        @Schema(nullable = true) Mismatch mismatch) {

    /** The amount of the newest notice refused for its amount, beside what the order asks for. */
    record Mismatch(
            @Schema(requiredMode = REQUIRED) long receivedVnd,
            @Schema(requiredMode = REQUIRED) long expectedVnd) {
    }
}
