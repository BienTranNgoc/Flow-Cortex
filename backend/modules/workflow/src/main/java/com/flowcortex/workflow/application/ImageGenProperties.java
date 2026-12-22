package com.flowcortex.workflow.application;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.workflow.image-gen.*}; read at startup.
 *
 * @param maxReferenceBytes the most all reference images of one {@code image.gen} step may weigh together
 */
@Validated
@ConfigurationProperties("flowcortex.workflow.image-gen")
record ImageGenProperties(@DefaultValue("41943040") @Positive long maxReferenceBytes) {
}
