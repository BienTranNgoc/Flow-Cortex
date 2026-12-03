package com.flowcortex.llm.image;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Keys and the shared deadline of the image providers: {@code flowcortex.llm.fal.api-key},
 * {@code flowcortex.llm.ideogram.api-key} and {@code flowcortex.llm.image.deadline}. A blank key leaves its
 * provider unconfigured; the Gemini image models use the Gemini key from {@code flowcortex.llm.gemini}.
 */
@ConfigurationProperties("flowcortex.llm")
record ImageProperties(Vendor fal, Vendor ideogram, Image image) {

    ImageProperties {
        fal = fal == null ? new Vendor(null) : fal;
        ideogram = ideogram == null ? new Vendor(null) : ideogram;
        image = image == null ? new Image(null) : image;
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

    record Image(Duration deadline) {

        Image {
            if (deadline == null) {
                deadline = Duration.ofSeconds(600);
            }
        }
    }
}
