package com.flowcortex.llm.image.selfhost;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.registry.ProbeCodes;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import org.junit.jupiter.api.Test;

class SelfhostImageRegisteredProviderTest {

    @Test
    void aMissingOrInvalidBaseUrlNamesTheSettingAndAValidOneNamesNone() {
        for (String url : new String[] {null, "", "  ", "http://example.com", "not a url"}) {
            SelfhostImageRegisteredProvider provider = new SelfhostImageRegisteredProvider(url);
            assertThat(provider.configStatus().configured()).as(String.valueOf(url)).isFalse();
            assertThat(provider.configStatus().missingSettings()).containsExactly("SELFHOST_IMAGE_BASE_URL");
        }
        for (String url : new String[] {"https://abc.ngrok-free.app", "http://image-server:8000"}) {
            SelfhostImageRegisteredProvider provider = new SelfhostImageRegisteredProvider(url);
            assertThat(provider.configStatus().configured()).as(url).isTrue();
            assertThat(provider.configStatus().missingSettings()).isEmpty();
        }
    }

    @Test
    void itIsAnImageProviderWithTheSelfhostKeyAndNoLiveCheck() {
        SelfhostImageRegisteredProvider provider = new SelfhostImageRegisteredProvider("http://image-server:8000");

        assertThat(provider.key()).isEqualTo("selfhost-image");
        assertThat(provider.category()).isEqualTo(ProviderCategory.IMAGE);
        assertThat(provider.liveCheckable()).isFalse();
        assertThat(provider.liveCheck().tested()).isFalse();
        assertThat(provider.slots()).isEmpty();
    }

    @Test
    void theAdminTestSendsNothingAndAnUnconfiguredProviderReportsMissingConfig() {
        ProbeResult configured = new SelfhostImageRegisteredProvider("http://image-server:8000")
                .testModel("flux-schnell");
        ProbeResult missing = new SelfhostImageRegisteredProvider("").testModel("flux-schnell");

        assertThat(configured.tested()).isFalse();
        assertThat(configured.ok()).isTrue();
        assertThat(missing.code()).isEqualTo(ProbeCodes.MISSING_CONFIG);
        assertThat(missing.missingSettings()).containsExactly("SELFHOST_IMAGE_BASE_URL");
    }

    @Test
    void itAcceptsExactlyFluxSchnellAndListsIt() {
        SelfhostImageRegisteredProvider provider = new SelfhostImageRegisteredProvider("http://image-server:8000");

        assertThat(provider.acceptsModelKey("flux-schnell")).isTrue();
        assertThat(provider.acceptsModelKey("nano-banana")).isFalse();
        assertThat(provider.acceptsModelKey(null)).isFalse();
        assertThat(provider.listModels().models()).extracting(model -> model.id()).containsExactly("flux-schnell");
        assertThat(provider.listModels().failure()).isNull();
    }
}
