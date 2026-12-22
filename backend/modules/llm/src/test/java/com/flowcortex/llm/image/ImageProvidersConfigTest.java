package com.flowcortex.llm.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.image.fal.FalImageAdapter;
import com.flowcortex.llm.image.fal.FalRegisteredProvider;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The port bean reports the models of the adapters it is given and the deadline the adapters share. */
class ImageProvidersConfigTest {

    private static final Duration DEADLINE = Duration.ofSeconds(90);

    @Test
    void thePortBeanIsBuiltFromTheAdaptersAndTheSharedDeadline() {
        ImageProperties properties = new ImageProperties(new ImageProperties.Vendor("key"), null,
                new ImageProperties.Image(DEADLINE), null);
        ImageProvidersConfig config = new ImageProvidersConfig();
        FalImageAdapter fal = config.falImageAdapter(properties, config.imageVendorHttp());

        ImageGeneration port = config.imageGeneration(List.of(fal),
                List.of(config.falRegisteredProvider(properties)), properties);

        assertThat(port.worstCase()).isEqualTo(DEADLINE);
        assertThat(port.providerOf("nano-banana")).contains(FalRegisteredProvider.KEY);
        assertThat(port.providerOf("ideogram-v3-turbo")).isEmpty();
    }

    @Test
    void theDeadlineDefaultsToTenMinutesWhenNoneIsConfigured() {
        ImageProperties properties = new ImageProperties(null, null, null, null);

        assertThat(new ImageProvidersConfig().imageGeneration(List.of(), List.of(), properties).worstCase())
                .isEqualTo(Duration.ofSeconds(600));
    }

    @Test
    void theSelfhostTimeoutDefaultsToThreeMinutesAndTheBaseUrlToBlank() {
        ImageProperties properties = new ImageProperties(null, null, null, null);

        assertThat(properties.selfhostImageBaseUrl()).isEmpty();
        assertThat(properties.selfhostImageTimeout()).isEqualTo(Duration.ofSeconds(180));
    }

    @Test
    void theSelfhostModelIsServedByItsProviderWhenTheUrlIsSetAndNotConfiguredWhenItIsNot() {
        ImageProvidersConfig config = new ImageProvidersConfig();
        ImageProperties set = new ImageProperties(null, null, null,
                new ImageProperties.SelfhostImage("http://image-server:8000", null));
        ImageProperties blank = new ImageProperties(null, null, null, null);

        ImageGeneration configured = config.imageGeneration(List.of(config.selfhostImageAdapter(set)),
                List.of(config.selfhostImageRegisteredProvider(set)), set);
        ImageGeneration unconfigured = config.imageGeneration(List.of(config.selfhostImageAdapter(blank)),
                List.of(config.selfhostImageRegisteredProvider(blank)), blank);

        assertThat(configured.providerOf("flux-schnell")).contains("selfhost-image");
        assertThat(unconfigured.providerOf("flux-schnell")).contains("selfhost-image");
        ImageOutcome outcome = unconfigured.generate("flux-schnell",
                new ImageRequest("a cup", null, null, null, null, null, null, null, null, null));
        assertThat(outcome).isInstanceOfSatisfying(ImageOutcome.Failed.class,
                failed -> assertThat(failed.reason()).isEqualTo(ImageOutcome.Reason.NOT_CONFIGURED));
    }
}
