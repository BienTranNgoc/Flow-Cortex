package com.flowcortex.billing.vietqr;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;

/** The order as it stands after a notice, flat, with what the notice came to. */
record SimulatedNoticeResponse(
        @JsonUnwrapped TopupOrderResponse order,
        @Schema(requiredMode = REQUIRED) NoticeOutcome outcome) {
}
