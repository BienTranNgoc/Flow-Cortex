package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageOutcome;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The closed table of design D-10: one code and one fixed sentence per outcome. */
class ImageGenOutcomesTest {

    private static final Map<ImageOutcome.Reason, String> CODES = Map.of(
            ImageOutcome.Reason.INVALID_REQUEST, "image_config_invalid",
            ImageOutcome.Reason.NOT_CONFIGURED, "provider_capability_unavailable",
            ImageOutcome.Reason.CONTENT_REFUSED, "image_refused",
            ImageOutcome.Reason.NO_RESULT, "provider_response_invalid",
            ImageOutcome.Reason.RATE_LIMITED, "provider_quota_exceeded",
            ImageOutcome.Reason.VENDOR_UNAVAILABLE, "provider_unavailable",
            ImageOutcome.Reason.VENDOR_REJECTED, "provider_request_failed",
            ImageOutcome.Reason.TIMEOUT, "provider_timeout");

    @Test
    void everyPortReasonMapsToItsCode() {
        assertThat(CODES).hasSameSizeAs(ImageOutcome.Reason.values());
        for (ImageOutcome.Reason reason : ImageOutcome.Reason.values()) {
            StepFailedException failure = ImageGenOutcomes.of(new ImageOutcome.Failed(reason, "503", "vendor said X"));

            assertThat(failure.code()).as(reason.name()).isEqualTo(CODES.get(reason));
            assertThat(failure.getMessage()).as(reason.name()).isNotBlank();
        }
    }

    @Test
    void theVendorDetailAndStatusNeverReachTheMessage() {
        for (ImageOutcome.Reason reason : ImageOutcome.Reason.values()) {
            StepFailedException failure = ImageGenOutcomes.of(
                    new ImageOutcome.Failed(reason, "STATUS-4711", "VENDOR-SECRET-DETAIL"));

            assertThat(failure.getMessage()).doesNotContain("STATUS-4711").doesNotContain("VENDOR-SECRET-DETAIL");
        }
    }

    @Test
    void theLocalFaultsHaveTheirOwnCodes() {
        assertThat(ImageGenOutcomes.configInvalid().code()).isEqualTo("image_config_invalid");
        assertThat(ImageGenOutcomes.responseInvalid().code()).isEqualTo("provider_response_invalid");
        assertThat(ImageGenOutcomes.storeUnavailable().code()).isEqualTo("store_unavailable");
        assertThat(ImageGenOutcomes.mediaDisabled().code()).isEqualTo("media_disabled");
        assertThat(ImageGenOutcomes.inputRejected("x").code()).isEqualTo("input_rejected");
    }

    @Test
    void everyCodeThisStepCanThrowHasATaxonomyRow() {
        for (String code : CODES.values()) {
            assertThat(StepFailureTaxonomy.rows()).as(code).containsKey(code);
        }
        assertThat(StepFailureTaxonomy.rows()).containsKeys("store_unavailable", "media_disabled", "input_rejected",
                "provider_busy");
    }

    @Test
    void theTwoNewCodesAreClassedAsInTheDesign() {
        assertThat(StepFailureTaxonomy.recordFor("image_refused").category()).isEqualTo("validation");
        assertThat(StepFailureTaxonomy.recordFor("image_refused").source()).isEqualTo("provider");
        assertThat(StepFailureTaxonomy.recordFor("image_config_invalid").category()).isEqualTo("configuration");
        assertThat(StepFailureTaxonomy.recordFor("image_config_invalid").source()).isEqualTo("system");
    }
}
