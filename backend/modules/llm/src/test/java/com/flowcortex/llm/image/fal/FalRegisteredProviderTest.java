package com.flowcortex.llm.image.fal;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.registry.ProbeResult;
import org.junit.jupiter.api.Test;

class FalRegisteredProviderTest {

    private final FalRegisteredProvider configured = new FalRegisteredProvider("fal-test-key-0123456789");

    private final FalRegisteredProvider unconfigured = new FalRegisteredProvider("");

    @Test
    void aMissingKeyNamesTheSettingAndAKeyThatIsSetIsConfigured() {
        assertThat(unconfigured.configStatus().configured()).isFalse();
        assertThat(unconfigured.configStatus().missingSettings()).containsExactly("FAL_KEY");
        assertThat(new FalRegisteredProvider(null).configStatus().missingSettings()).containsExactly("FAL_KEY");
        assertThat(configured.configStatus().configured()).isTrue();
        assertThat(configured.configStatus().missingSettings()).isEmpty();
    }

    @Test
    void itAcceptsExactlyItsOwnModelKeys() {
        assertThat(configured.acceptsModelKey("nano-banana")).isTrue();
        assertThat(configured.acceptsModelKey("imagen-4")).isTrue();
        assertThat(configured.acceptsModelKey("nano-banana-pro")).isFalse();
        assertThat(configured.acceptsModelKey("ideogram")).isFalse();
        assertThat(configured.acceptsModelKey("fal-ai/nano-banana")).isFalse();
        assertThat(configured.acceptsModelKey(null)).isFalse();
    }

    @Test
    void theAdminTestSendsNothingAndAnswersNotTestedWhenConfigured() {
        ProbeResult result = configured.testModel("nano-banana");

        assertThat(result.tested()).isFalse();
        assertThat(result.ok()).isTrue();
        assertThat(result.missingSettings()).isEmpty();
    }

    @Test
    void theAdminTestNamesTheMissingSettingWhenNotConfigured() {
        ProbeResult result = unconfigured.testModel("nano-banana");

        assertThat(result.tested()).isFalse();
        assertThat(result.ok()).isFalse();
        assertThat(result.missingSettings()).containsExactly("FAL_KEY");
    }

}
