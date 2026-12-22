package com.flowcortex.llm.image;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Keys and the shared deadline of the image providers: {@code flowcortex.llm.fal.api-key},
 * {@code flowcortex.llm.ideogram.api-key}, {@code flowcortex.llm.image.deadline} and the self-hosted server's
 * {@code flowcortex.llm.selfhost-image.base-url} and {@code .timeout}. A blank key leaves its
 * provider unconfigured; the Gemini image models use the Gemini key from {@code flowcortex.llm.gemini}.
 */
@ConfigurationProperties("flowcortex.llm")
record ImageProperties(Vendor fal, Vendor ideogram, Image image, SelfhostImage selfhostImage) {

    ImageProperties {
        fal = fal == null ? new Vendor(null) : fal;
        ideogram = ideogram == null ? new Vendor(null) : ideogram;
        image = image == null ? new Image(null) : image;
        selfhostImage = selfhostImage == null ? new SelfhostImage(null, null) : selfhostImage;
    }

    String selfhostImageBaseUrl() {
        return selfhostImage.baseUrl();
    }

    Duration selfhostImageTimeout() {
        return selfhostImage.timeout();
    }

    String falApiKey() {
        return fal.apiKey();
    }

    String ideogramApiKey() {
        return ideogram.apiKey();
    }

    Duration deadline() {
        return image.deadline();
    }

    record Vendor(String apiKey) {

        Vendor {
            apiKey = apiKey == null ? "" : apiKey.strip();
        }
    }

    /**
     * {@code flowcortex.llm.selfhost-image}: the server's base URL (blank leaves the provider unconfigured) and
     * its own call timeout, 180 s by default because a T4 takes minutes per image.
     */
    record SelfhostImage(String baseUrl, Duration timeout) {

        SelfhostImage {
            baseUrl = baseUrl == null ? "" : baseUrl.strip();
            if (timeout == null) {
                timeout = Duration.ofSeconds(180);
            }
        }
    }

    record Image(Duration deadline) {

        Image {
            if (deadline == null) {
                deadline = Duration.ofSeconds(600);
            }
        }
    }
}
