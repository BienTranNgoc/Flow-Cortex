package com.flowcortex.llm.api;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/**
 * One model a capability can run, as the catalog lists it. The labels and the tier are display data an admin
 * sets and may be absent.
 */
public record ModelOption(
        @Schema(requiredMode = RequiredMode.REQUIRED) String modelKey,
        @Schema(requiredMode = RequiredMode.REQUIRED) String providerKey,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String vendorLabel,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String makerLabel,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) String tier) {
}
