package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.ModelOption;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link StepPins#fault}: when a pin is judged, and what a refusal says. */
class StepPinsTest {

    private static final List<ModelOption> ROWS = List.of(row("kling-2", "premium"), row("seedance-1-pro", "standard"));

    private static ModelOption row(String key, String tier) {
        return new ModelOption(key, "fal", null, null, tier);
    }

    @Test
    void aRunnableModelPasses() {
        assertThat(StepPins.fault("generate_video", null, "{\"model\":\"seedance-1-pro\"}", ROWS)).isNull();
    }

    @Test
    void aDisabledOrUnknownModelListsTheRunnableKeys() {
        assertThat(StepPins.fault("generate_video", null, "{\"model\":\"veo-3\"}", ROWS))
                .isEqualTo("model: MODEL_NOT_RUNNABLE (kling-2, seedance-1-pro)");
        assertThat(StepPins.fault("generate_video", null, "{\"model\":\"sora\"}", ROWS))
                .startsWith("model: MODEL_NOT_RUNNABLE");
    }

    @Test
    void aTypeWithNoRowsTakesNoPin() {
        assertThat(StepPins.fault("echo", null, "{\"model\":\"gemini-3.8-flash\"}", List.of()))
                .isEqualTo("model: NO_RUNNABLE_MODELS");
        assertThat(StepPins.fault("echo", null, "{\"tier\":\"standard\"}", List.of()))
                .isEqualTo("tier: NO_RUNNABLE_MODELS");
    }

    @Test
    void aTierMustBeCarriedByARunnableRow() {
        List<ModelOption> standardOnly = List.of(row("seedance-1-pro", "standard"), row("plain", null));
        assertThat(StepPins.fault("generate_video", null, "{\"tier\":\"standard\"}", standardOnly)).isNull();
        assertThat(StepPins.fault("generate_video", null, "{\"tier\":\"premium\"}", standardOnly))
                .isEqualTo("tier: TIER_NOT_OFFERED (standard)");
        assertThat(StepPins.fault("generate_video", null, "{\"tier\":\"gold\"}", standardOnly))
                .isEqualTo("tier: TIER_NOT_OFFERED (standard)");
    }

    @Test
    void rowsThatCarryNoTierOfferNone() {
        assertThat(StepPins.fault("generate_video", null, "{\"tier\":\"cheap\"}", List.of(row("plain", null))))
                .isEqualTo("tier: TIER_NOT_OFFERED (none)");
    }

    @Test
    void bothKeysAreRefused() {
        assertThat(StepPins.fault("generate_video", null,
                "{\"model\":\"seedance-1-pro\",\"tier\":\"standard\"}", ROWS))
                .isEqualTo("model, tier: BOTH_PINS (pin a model or a tier, not both)");
    }

    @Test
    void aNonTextPinIsRefused() {
        assertThat(StepPins.fault("generate_video", null, "{\"model\":42}", ROWS)).isEqualTo("model: NOT_TEXT");
        assertThat(StepPins.fault("generate_video", null, "{\"tier\":[\"standard\"]}", ROWS))
                .isEqualTo("tier: NOT_TEXT");
    }

    @Test
    void aKeptPinOfAModelSwitchedOffLaterSaves() {
        String stored = "{\"model\":\"veo-3\",\"prompt\":\"a\"}";
        assertThat(StepPins.fault("generate_video", stored, "{\"prompt\":\"b\",\"model\":\"veo-3\"}", ROWS)).isNull();
    }

    @Test
    void aChangedPinIsJudged() {
        assertThat(StepPins.fault("generate_video", "{\"model\":\"seedance-1-pro\"}", "{\"model\":\"veo-3\"}", ROWS))
                .startsWith("model: MODEL_NOT_RUNNABLE");
    }

    @Test
    void aNullStoredConfigIsJudged() {
        assertThat(StepPins.fault("generate_video", null, "{\"model\":\"veo-3\"}", ROWS))
                .startsWith("model: MODEL_NOT_RUNNABLE");
    }

    @Test
    void noPinInTheSentConfigJudgesNothing() {
        assertThat(StepPins.fault("echo", null, "{\"text\":\"a\"}", List.of())).isNull();
        assertThat(StepPins.fault("echo", "{\"model\":\"x\"}", "{\"text\":\"a\"}", List.of())).isNull();
        assertThat(StepPins.fault("echo", null, null, List.of())).isNull();
        assertThat(StepPins.fault("echo", null, "{\"model\":null}", List.of())).isNull();
    }

    @Test
    void aConfigThatIsNotAnObjectIsLeftToOtherRules() {
        assertThat(StepPins.fault("echo", null, "[1]", List.of())).isNull();
        assertThat(StepPins.fault("echo", null, "not json", List.of())).isNull();
    }

    @Test
    void onlyAWriteThatHoldsAChangedPinNeedsTheModelRows() {
        assertThat(StepPins.judges(null, "{\"model\":\"a\"}")).isTrue();
        assertThat(StepPins.judges("{\"model\":\"a\"}", "{\"model\":\"a\"}")).isFalse();
        assertThat(StepPins.judges(null, "{\"x\":1}")).isFalse();
        assertThat(StepPins.judges(null, null)).isFalse();
    }
}
