package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.application.ShareExpiry;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/**
 * The target tier and, for {@code unlisted} only, when the share key stops working: absent keeps the expiry a live
 * key has, {@code null} removes it. {@code expiresAt} is a tree so the two can be told apart, and so a bad value is
 * a 422 that names the field, not a body binding failure with no field; the service parses it.
 */
record SetVisibilityRequest(
        @NotNull @Pattern(regexp = "private|unlisted|public")
        @Schema(allowableValues = {"private", "unlisted", "public"}) String visibility,
        @Schema(nullable = true, type = "string", format = "date-time",
                description = "Absent keeps the current expiry of a live link; null removes it") JsonNode expiresAt) {

    WorkflowVisibility target() {
        return WorkflowVisibility.valueOf(visibility.toUpperCase(Locale.ROOT));
    }

    ShareExpiry expiry() {
        if (expiresAt == null) {
            return ShareExpiry.KEEP;
        }
        if (expiresAt.isNull()) {
            return ShareExpiry.NONE;
        }
        return ShareExpiry.at(expiresAt.isString() ? expiresAt.stringValue() : expiresAt.toString());
    }
}
