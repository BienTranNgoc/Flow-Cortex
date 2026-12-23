package com.flowcortex.asset.application;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.assets.*} ({@code application.yml} carries the default). Files uploaded straight
 * into the library never expire, so each space is capped.
 */
@Validated
@ConfigurationProperties("flowcortex.assets")
record AssetLibraryProperties(@Positive long uploadMaxBytesPerSpace) {
}
