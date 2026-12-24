package com.flowcortex.cvcheck.application;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.cvcheck.studio.*}; read once at startup.
 *
 * @param enabled         off answers every CV document endpoint except deletion with 503
 * @param memberPerMinute calls to the CV document endpoints per member per minute
 */
@Validated
@ConfigurationProperties("flowcortex.cvcheck.studio")
public record CvStudioProperties(boolean enabled, @Min(1) int memberPerMinute) {
}
