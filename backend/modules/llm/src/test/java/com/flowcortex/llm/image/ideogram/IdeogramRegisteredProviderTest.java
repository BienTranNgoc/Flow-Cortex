package com.flowcortex.llm.image.ideogram;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.registry.ProbeCodes;
import com.flowcortex.llm.registry.ProbeResult;
import java.util.List;
import org.junit.jupiter.api.Test;

class IdeogramRegisteredProviderTest {

    @Test
    void aMissingKeyNamesTheSettingAndAConfiguredOneNamesNone() {
        assertThat(new IdeogramRegisteredProvider(null).configStatus().missingSettings())
                .containsExactly("IDEOGRAM_API_KEY");
        assertThat(new IdeogramRegisteredProvider("  ").configStatus().configured()).isFalse();
        assertThat(new IdeogramRegisteredProvider("a-key-value").configStatus().configured()).isTrue();
        assertThat(new IdeogramRegisteredProvider("a-key-value").configStatus().missingSettings()).isEmpty();
    }

    @Test
    void theAdminTestIsNotTestedAndSendsNothing() {
        IdeogramRegisteredProvider provider = new IdeogramRegisteredProvider("a-key-value");

        assertThat(provider.liveCheckable()).isFalse();
        ProbeResult tested = provider.testModel("ideogram-v3-turbo");
        assertThat(tested.tested()).isFalse();
        assertThat(tested.ok()).isTrue();
        assertThat(provider.liveCheck().tested()).isFalse();
    }

    @Test
    void anUnconfiguredProviderReportsMissingConfigInsteadOfTesting() {
        ProbeResult tested = new IdeogramRegisteredProvider("").testModel("ideogram-v3-turbo");

        assertThat(tested.tested()).isFalse();
        assertThat(tested.code()).isEqualTo(ProbeCodes.MISSING_CONFIG);
        assertThat(tested.missingSettings()).containsExactly("IDEOGRAM_API_KEY");
    }

    @Test
    void itAcceptsExactlyItsOwnModelKeysAndListsThem() {
        IdeogramRegisteredProvider provider = new IdeogramRegisteredProvider("a-key-value");

        for (String key : List.of("ideogram-v3-turbo", "ideogram-v3-default", "ideogram-v3-quality")) {
            assertThat(provider.acceptsModelKey(key)).as(key).isTrue();
        }
        assertThat(provider.acceptsModelKey("ideogram")).isFalse();
        assertThat(provider.acceptsModelKey(null)).isFalse();
        assertThat(provider.acceptsModelKey("nano-banana")).isFalse();
        assertThat(provider.listModels().models()).extracting(model -> model.id())
                .containsExactlyInAnyOrder("ideogram-v3-turbo", "ideogram-v3-default", "ideogram-v3-quality");
        assertThat(provider.listModels().failure()).isNull();
    }
}
