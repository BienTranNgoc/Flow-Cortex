package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.ImageGenFixtures.JPEG;
import static com.flowcortex.workflow.application.ImageGenFixtures.MEDIA_BUCKET;
import static com.flowcortex.workflow.application.ImageGenFixtures.generated;
import static com.flowcortex.workflow.application.ImageGenFixtures.oneReference;
import static com.flowcortex.workflow.application.ImageGenFixtures.stored;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Every way an {@code image.gen} step fails: its code, its fixed sentence, and nothing of the member's in a log. */
@ExtendWith(OutputCaptureExtension.class)
class ImageGenStepExecutorFailureTest {

    private static final String PROMPT = "SECRET-FOX-PROMPT";
    private static final String DETAIL = "VENDOR-DETAIL-4711";
    private static final String REFERENCE_NAME = "secret-reference-name.jpg";

    private static final Map<ImageOutcome.Reason, String> CODES = Map.of(
            ImageOutcome.Reason.INVALID_REQUEST, "image_config_invalid",
            ImageOutcome.Reason.NOT_CONFIGURED, "provider_capability_unavailable",
            ImageOutcome.Reason.CONTENT_REFUSED, "image_refused",
            ImageOutcome.Reason.NO_RESULT, "provider_response_invalid",
            ImageOutcome.Reason.RATE_LIMITED, "provider_quota_exceeded",
            ImageOutcome.Reason.VENDOR_UNAVAILABLE, "provider_unavailable",
            ImageOutcome.Reason.VENDOR_REJECTED, "provider_request_failed",
            ImageOutcome.Reason.TIMEOUT, "provider_timeout");

    private final ImageGenFixtures fixtures = new ImageGenFixtures();

    private StepFailedException run(String config, String input) {
        try {
            fixtures.executor().execute(fixtures.context(config, input));
        } catch (StepFailedException e) {
            return e;
        }
        throw new AssertionError("the step did not fail");
    }

    @Test
    void everyPortOutcomeFailsTheStepWithItsCodeAndNoVendorWords() {
        for (ImageOutcome.Reason reason : ImageOutcome.Reason.values()) {
            fixtures.answers(new ImageOutcome.Failed(reason, "STATUS-4711", DETAIL));

            StepFailedException failed = run("{\"model\":\"nano-banana\"}", PROMPT);

            assertThat(failed.code()).as(reason.name()).isEqualTo(CODES.get(reason));
            assertThat(failed.getMessage()).as(reason.name()).doesNotContain(DETAIL).doesNotContain("STATUS-4711")
                    .doesNotContain(PROMPT);
        }
    }

    @Test
    void anObjectStoreWriteFailureFailsStoreUnavailableAndRegistersNothingMore() {
        fixtures.answers(generated(JPEG, JPEG));
        doThrow(new MediaStoreUnavailableException("secret bucket path", new RuntimeException()))
                .when(fixtures.media).putStepOutput(any(), anyInt(), anyInt(), anyString(), anyString(), any());
        StepContext context = fixtures.context("{\"model\":\"nano-banana\",\"numImages\":2}", PROMPT);

        StepFailedException failed = null;
        try {
            fixtures.executor().execute(context);
        } catch (StepFailedException e) {
            failed = e;
        }

        assertThat(failed).isNotNull();
        assertThat(failed.code()).isEqualTo("store_unavailable");
        assertThat(failed.getMessage()).doesNotContain("secret");
        assertThat(context.storedOutputs()).isEmpty();
    }

    @Test
    void mediaSwitchedOffAtDispatchFailsMediaDisabledAndCallsNoVendor() {
        fixtures.answers(generated(JPEG));
        when(fixtures.media.isEnabled()).thenReturn(false);

        StepFailedException failed = run("{\"model\":\"nano-banana\"}", PROMPT);

        assertThat(failed.code()).isEqualTo("media_disabled");
        assertThat(fixtures.requests).isEmpty();
        verify(fixtures.images, never()).generate(anyString(), any());
    }

    @Test
    void aFailingCallLogsNoPromptNoReferenceNameNoVendorDetailAndNoBytes(CapturedOutput output) {
        String key = fixtures.runKey(REFERENCE_NAME);
        fixtures.serves(key, JPEG);
        fixtures.answers(new ImageOutcome.Failed(ImageOutcome.Reason.CONTENT_REFUSED, "STATUS-4711", DETAIL));

        try {
            fixtures.executor().execute(fixtures.context(oneReference(""), PROMPT, stored(MEDIA_BUCKET, key)));
        } catch (StepFailedException expected) {
            assertThat(expected.getMessage()).doesNotContain(PROMPT).doesNotContain(REFERENCE_NAME);
        }

        assertThat(output.getAll()).contains("Image step failed").contains("nano-banana").contains("fal")
                .doesNotContain(PROMPT).doesNotContain(DETAIL).doesNotContain("STATUS-4711")
                .doesNotContain(REFERENCE_NAME).doesNotContain("GeneratedImage[");
    }

    @Test
    void aStoreFailureOnAReferenceAndOnAnOutputLogsNoPromptEither(CapturedOutput output) {
        when(fixtures.media.openDownloadable(MEDIA_BUCKET, fixtures.runKey(REFERENCE_NAME)))
                .thenThrow(new MediaStoreUnavailableException("path " + REFERENCE_NAME, new RuntimeException()));
        try {
            fixtures.executor().execute(fixtures.context(oneReference(""), PROMPT,
                    stored(MEDIA_BUCKET, fixtures.runKey(REFERENCE_NAME))));
        } catch (StepFailedException expected) {
            assertThat(expected.code()).isEqualTo("store_unavailable");
        }
        fixtures.answers(generated(JPEG));
        doThrow(new MediaStoreUnavailableException("path " + REFERENCE_NAME, new RuntimeException()))
                .when(fixtures.media).putStepOutput(any(), anyInt(), anyInt(), anyString(), anyString(), any());
        try {
            fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana\"}", PROMPT));
        } catch (StepFailedException expected) {
            assertThat(expected.code()).isEqualTo("store_unavailable");
        }

        assertThat(output.getAll()).doesNotContain(PROMPT).doesNotContain(REFERENCE_NAME);
    }

    @Test
    void aSuccessLogsTheModelProviderAndCountOnly(CapturedOutput output) {
        fixtures.answers(generated(JPEG));

        fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana\",\"prompt\":\"" + PROMPT + "\"}", null));

        assertThat(output.getAll()).contains("Image step generated").contains("count=1").doesNotContain(PROMPT);
    }
}
