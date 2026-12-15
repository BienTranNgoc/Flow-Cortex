package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.ImageGenFixtures.JPEG;
import static com.flowcortex.workflow.application.ImageGenFixtures.MEDIA_BUCKET;
import static com.flowcortex.workflow.application.ImageGenFixtures.PDF;
import static com.flowcortex.workflow.application.ImageGenFixtures.PNG;
import static com.flowcortex.workflow.application.ImageGenFixtures.generated;
import static com.flowcortex.workflow.application.ImageGenFixtures.oneReference;
import static com.flowcortex.workflow.application.ImageGenFixtures.stored;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** {@code image.gen}: the prompt, the references, the call and the files it leaves. */
class ImageGenStepExecutorTest {

    private static final String PROMPT_REQUIRED = "This step needs a description of the image";

    private final ObjectMapper json = new ObjectMapper();
    private final ImageGenFixtures fixtures = new ImageGenFixtures();

    private static StepFailedException failure(Runnable run) {
        try {
            run.run();
        } catch (StepFailedException e) {
            return e;
        }
        throw new AssertionError("the step did not fail");
    }

    @Test
    void theConfigPromptWinsOverTheInput() {
        fixtures.answers(generated(JPEG));

        fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana\",\"prompt\":\"a red fox\"}",
                "ignored text"));

        assertThat(fixtures.lastRequest().prompt()).isEqualTo("a red fox");
    }

    @Test
    void theTrimmedInputIsThePromptWhenTheConfigHasNone() {
        fixtures.answers(generated(JPEG));

        fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana\"}", "  a red fox \n"));
        fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana\",\"prompt\":\"   \"}", "a blue fox"));

        assertThat(fixtures.requests).extracting(ImageRequest::prompt).containsExactly("a red fox", "a blue fox");
    }

    @Test
    void aBlankOrAbsentPromptFailsInputRejectedAndCallsNoVendor() {
        fixtures.answers(generated(JPEG));
        ImageGenStepExecutor executor = fixtures.executor();

        for (String input : new String[] {null, "", "   ", "null"}) {
            StepFailedException failed = failure(() -> executor.execute(
                    fixtures.context("{\"model\":\"nano-banana\"}", input)));

            assertThat(failed.code()).isEqualTo("input_rejected");
            assertThat(failed.getMessage()).isEqualTo(PROMPT_REQUIRED);
        }
        assertThat(fixtures.requests).isEmpty();
    }

    @Test
    void aResolvedPromptOverTheModelsCapFailsNamingTheCapAndNotTheText() {
        fixtures.answers(generated(JPEG));
        String text = "SECRET-FOX " + "x".repeat(2500);

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context("{\"model\":\"ideogram-v3-default\"}", text)));

        assertThat(failed.code()).isEqualTo("input_rejected");
        assertThat(failed.getMessage()).contains("2000").doesNotContain("SECRET-FOX");
        assertThat(fixtures.requests).isEmpty();
    }

    @Test
    void aModelWithoutAPerModelCapTakesUpToTheCeiling() {
        fixtures.answers(generated(JPEG));

        fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana-pro\"}", "x".repeat(8000)));

        assertThat(fixtures.lastRequest().prompt()).hasSize(8000);
        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context("{\"model\":\"nano-banana-pro\"}", "x".repeat(8001))));
        assertThat(failed.getMessage()).contains("8000");
    }

    @Test
    void aReferenceUnderTheRunsPrefixIsReadAndPassedWithItsSniffedType() {
        String key = fixtures.runKey("image-1.jpg");
        fixtures.serves(key, JPEG);
        fixtures.answers(generated(PNG));

        fixtures.executor().execute(fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, key)));

        assertThat(fixtures.lastRequest().referenceImages()).hasSize(1);
        assertThat(fixtures.lastRequest().referenceImages().getFirst().mediaType()).isEqualTo("image/jpeg");
        assertThat(fixtures.lastRequest().referenceImages().getFirst().bytes()).isEqualTo(JPEG);
    }

    @Test
    void referencesArePassedInTheOrderOfTheEntries() {
        String first = fixtures.runKey("image-1.jpg");
        String second = fixtures.runKey("image-2.png");
        fixtures.serves(first, JPEG);
        fixtures.serves(second, PNG);
        fixtures.answers(generated(PNG));
        String config = "{\"model\":\"nano-banana\",\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\"a\","
                + "\"inputKey\":\"a\"},{\"stepOrder\":2,\"outputName\":\"b\",\"inputKey\":\"b\"}]}";
        String storedInput = "[{\"key\":\"a\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + first + "\"},"
                + "{\"key\":\"b\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + second + "\"}]";

        fixtures.executor().execute(fixtures.context(config, "a fox", storedInput));

        assertThat(fixtures.lastRequest().referenceImages()).extracting(ImageRequest.ReferenceImage::mediaType)
                .containsExactly("image/jpeg", "image/png");
    }

    @Test
    void aReferenceOutsideTheRunsPrefixFailsInputRejectedAndIsNeverRead() {
        String foreign = "runs/" + java.util.UUID.randomUUID() + "/steps/2/attempts/1/image-1.jpg";
        fixtures.serves(foreign, JPEG);
        fixtures.answers(generated(JPEG));

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, foreign))));

        assertThat(failed.code()).isEqualTo("input_rejected");
        verify(fixtures.media, never()).openDownloadable(anyString(), anyString());
        assertThat(fixtures.requests).isEmpty();
    }

    @Test
    void aReferenceWithADotDotSegmentIsNotUnderThePrefix() {
        String sneaky = "runs/" + fixtures.runId + "/../" + java.util.UUID.randomUUID() + "/x.jpg";

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, sneaky))));

        assertThat(failed.code()).isEqualTo("input_rejected");
        verify(fixtures.media, never()).openDownloadable(anyString(), anyString());
    }

    @Test
    void aReferenceInTheUploadsBucketFailsInputRejected() {
        String key = fixtures.runKey("voice.wav");
        when(fixtures.media.openDownloadable(eq("flowcortex-uploads"), eq(key)))
                .thenThrow(new IllegalArgumentException("Only objects in the media bucket are readable"));

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored("flowcortex-uploads", key))));

        assertThat(failed.code()).isEqualTo("input_rejected");
        assertThat(fixtures.requests).isEmpty();
    }

    @Test
    void aReferenceThatIsNotAPngJpegOrWebpFailsInputRejectedWhateverItsName() {
        String key = fixtures.runKey("a.png");
        fixtures.serves(key, PDF);

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, key))));

        assertThat(failed.code()).isEqualTo("input_rejected");
        assertThat(failed.getMessage()).doesNotContain("a.png").doesNotContain(key);
    }

    @Test
    void aReferenceOverTenMiBFailsInputRejected() {
        String key = fixtures.runKey("big.jpg");
        byte[] big = Arrays.copyOf(JPEG, ImageBytes.MAX_BYTES + 1);
        fixtures.serves(key, big);

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, key))));

        assertThat(failed.code()).isEqualTo("input_rejected");
        assertThat(fixtures.requests).isEmpty();
    }

    @Test
    void referencesBeyondTheTotalCapFailBeforeAnyVendorCall() {
        String first = fixtures.runKey("1.jpg");
        String second = fixtures.runKey("2.jpg");
        fixtures.serves(first, JPEG);
        fixtures.serves(second, JPEG);
        fixtures.answers(generated(JPEG));
        String config = "{\"model\":\"nano-banana\",\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\"a\","
                + "\"inputKey\":\"a\"},{\"stepOrder\":2,\"outputName\":\"b\",\"inputKey\":\"b\"}]}";
        String storedInput = "[{\"key\":\"a\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + first + "\"},"
                + "{\"key\":\"b\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + second + "\"}]";

        StepFailedException failed = failure(() -> fixtures.executor(JPEG.length * 2L - 1)
                .execute(fixtures.context(config, "a fox", storedInput)));

        assertThat(failed.code()).isEqualTo("input_rejected");
        assertThat(fixtures.requests).isEmpty();
        fixtures.executor(JPEG.length * 2L).execute(fixtures.context(config, "a fox", storedInput));
        assertThat(fixtures.lastRequest().referenceImages()).hasSize(2);
    }

    @Test
    void aMissingObjectFailsInputRejectedButAnOutageFailsStoreUnavailable() {
        String missing = fixtures.runKey("gone.jpg");
        String outage = fixtures.runKey("down.jpg");
        when(fixtures.media.openDownloadable(eq(MEDIA_BUCKET), eq(missing))).thenThrow(
                new MediaStoreUnavailableException("not served", new NoSuchKeyException()));
        when(fixtures.media.openDownloadable(eq(MEDIA_BUCKET), eq(outage))).thenThrow(
                new MediaStoreUnavailableException("not served", new IllegalStateException("connection reset")));

        StepFailedException gone = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, missing))));
        StepFailedException down = failure(() -> fixtures.executor().execute(
                fixtures.context(oneReference(""), "a fox", stored(MEDIA_BUCKET, outage))));

        assertThat(gone.code()).isEqualTo("input_rejected");
        assertThat(down.code()).isEqualTo("store_unavailable");
    }

    @Test
    void anOptionalReferenceThatTheSourceDidNotRecordLeavesAutoAspectWithoutAReference() {
        fixtures.answers(generated(JPEG));
        String config = "{\"model\":\"nano-banana\",\"aspectRatio\":\"auto\",\"outputInputs\":[{\"stepOrder\":2,"
                + "\"outputName\":\"image-1.jpg\",\"inputKey\":\"ref\",\"optional\":true}]}";

        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context(config, "a fox", "[]")));

        assertThat(failed.code()).isEqualTo("image_config_invalid");
        assertThat(fixtures.requests).isEmpty();
    }

    @Test
    void autoAspectWithAResolvedReferenceRuns() {
        String key = fixtures.runKey("image-1.jpg");
        fixtures.serves(key, JPEG);
        fixtures.answers(generated(JPEG));
        String config = oneReference("\"aspectRatio\":\"auto\",");

        fixtures.executor().execute(fixtures.context(config, "a fox", stored(MEDIA_BUCKET, key)));

        assertThat(fixtures.lastRequest().aspectRatio()).isEqualTo("auto");
    }

    @Test
    void aStoredConfigThatNoLongerParsesFailsImageConfigInvalid() {
        StepFailedException failed = failure(() -> fixtures.executor().execute(
                fixtures.context("{\"model\":\"dall-e\"}", "a fox")));

        assertThat(failed.code()).isEqualTo("image_config_invalid");
    }

    @Test
    void theIdeogramOptionsReachThePort() {
        fixtures.answers(generated(JPEG, JPEG));

        fixtures.executor().execute(fixtures.context("{\"model\":\"ideogram-v3-quality\",\"numImages\":2,\"seed\":7,"
                + "\"style\":\"photoreal\",\"magicPrompt\":\"OFF\",\"negativePrompt\":\"blur\"}", "a fox"));

        ImageRequest request = fixtures.lastRequest();
        assertThat(request.count()).isEqualTo(2);
        assertThat(request.seed()).isEqualTo(7L);
        assertThat(request.style()).isEqualTo("photoreal");
        assertThat(request.magicPrompt()).isEqualTo("OFF");
        assertThat(request.negativePrompt()).isEqualTo("blur");
        verify(fixtures.images).generate(eq("ideogram-v3-quality"), any());
    }

    @Test
    void twoJpegsAreStoredAsNumberedFilesAndDescribedInTheOutput() throws Exception {
        fixtures.answers(generated(JPEG, JPEG));
        StepContext context = fixtures.context("{\"model\":\"nano-banana\",\"numImages\":2}", "a fox");

        String output = fixtures.executor().execute(context);

        JsonNode tree = json.readTree(output);
        assertThat(tree.path("model").asText()).isEqualTo("nano-banana");
        assertThat(tree.path("provider").asText()).isEqualTo("fal");
        assertThat(tree.path("requested").asInt()).isEqualTo(2);
        assertThat(tree.path("count").asInt()).isEqualTo(2);
        assertThat(tree.path("images")).hasSize(2);
        assertThat(tree.path("images").get(0).path("name").asText()).isEqualTo("image-1.jpg");
        assertThat(tree.path("images").get(0).path("mime").asText()).isEqualTo("image/jpeg");
        assertThat(tree.path("images").get(0).path("bytes").asInt()).isEqualTo(JPEG.length);
        assertThat(tree.path("images").get(1).path("name").asText()).isEqualTo("image-2.jpg");
        assertThat(context.storedOutputs()).extracting(output1 -> output1.name())
                .containsExactly("image-1.jpg", "image-2.jpg");
        verify(fixtures.media).putStepOutput(fixtures.runId, 3, 1, "image-1.jpg", "image/jpeg", JPEG);
        verify(fixtures.media).putStepOutput(fixtures.runId, 3, 1, "image-2.jpg", "image/jpeg", JPEG);
    }

    @Test
    void theFileFollowsTheBytesNotTheFormatThatWasAskedFor() throws Exception {
        fixtures.answers(generated(PNG));
        StepContext context = fixtures.context("{\"model\":\"nano-banana\",\"outputFormat\":\"jpeg\"}", "a fox");

        String output = fixtures.executor().execute(context);

        JsonNode image = json.readTree(output).path("images").get(0);
        assertThat(image.path("name").asText()).isEqualTo("image-1.png");
        assertThat(image.path("mime").asText()).isEqualTo("image/png");
    }

    @Test
    void aModelWithoutACountReportsOneRequestedAndTheDefaultCountOneOtherwise() throws Exception {
        fixtures.answers(generated(PNG));

        String pro = fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana-pro\"}", "a fox"));
        String banana = fixtures.executor().execute(fixtures.context("{\"model\":\"nano-banana\"}", "a fox"));

        assertThat(json.readTree(pro).path("requested").asInt()).isEqualTo(1);
        assertThat(json.readTree(pro).path("provider").asText()).isEqualTo("gemini-image");
        assertThat(json.readTree(banana).path("requested").asInt()).isEqualTo(1);
    }

    @Test
    void bytesThatAreNotAnImageFailProviderResponseInvalidAndStoreNothing() {
        fixtures.answers(generated(JPEG, "<html>nope</html>".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        StepContext context = fixtures.context("{\"model\":\"nano-banana\",\"numImages\":2}", "a fox");

        StepFailedException failed = failure(() -> fixtures.executor().execute(context));

        assertThat(failed.code()).isEqualTo("provider_response_invalid");
        verify(fixtures.media, never()).putStepOutput(any(), anyInt(), anyInt(), anyString(), anyString(), any());
        assertThat(context.storedOutputs()).isEmpty();
    }

    @Test
    void emptyAndOversizedVendorImagesAreRefusedToo() {
        for (byte[] bad : new byte[][] {new byte[0], Arrays.copyOf(JPEG, ImageBytes.MAX_BYTES + 1)}) {
            fixtures.answers(generated(bad));

            StepFailedException failed = failure(() -> fixtures.executor().execute(
                    fixtures.context("{\"model\":\"nano-banana\"}", "a fox")));

            assertThat(failed.code()).isEqualTo("provider_response_invalid");
        }
    }

    @Test
    void theExecutorDeclaresInlineProviderPoolOutputInputsAndRegistration() {
        ImageGenStepExecutor executor = fixtures.executor();

        assertThat(executor.type()).isEqualTo("image.gen");
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.INLINE);
        assertThat(executor.pool()).isEqualTo(StepExecutor.Pool.PROVIDER);
        assertThat(executor.readsOutputInputs()).isTrue();
        assertThat(executor.registersStoredOutputs()).isTrue();
        assertThat(executor.inputPolicy("{\"model\":\"nano-banana\"}")).isEqualTo(StepExecutor.InputPolicy.RESOLVED);
        assertThat(executor.bindsRunInputs()).isFalse();
    }

    @Test
    void theStepIsAvailableOnlyWhileMediaIsOnAndRefusesStartWith503MediaDisabled() {
        ImageGenStepExecutor executor = fixtures.executor();
        assertThat(executor.available()).isTrue();

        when(fixtures.media.isEnabled()).thenReturn(false);

        assertThat(executor.available()).isFalse();
        var refusal = executor.unavailableRefusal();
        assertThat(refusal.getStatusCode().value()).isEqualTo(503);
        assertThat(refusal.getDetailMessageCode()).isEqualTo("media.disabled");
    }

    @Test
    void theRateLineIsOneLinePerImageOfThePinnedModelAtItsProvider() {
        ImageGenStepExecutor executor = fixtures.executor();

        List<RateLine> lines = executor.rateLines("{\"model\":\"ideogram-v3-quality\",\"numImages\":3}");

        assertThat(lines).hasSize(1);
        RateLine line = lines.getFirst();
        assertThat(line.rateCardRef()).isEqualTo("image.gen");
        assertThat(line.pricingUnit()).isEqualTo(PricingUnit.PER_IMAGE);
        assertThat(line.providerKey()).isEqualTo("ideogram");
        assertThat(line.modelKey()).isEqualTo("ideogram-v3-quality");
        assertThat(line.dimensions()).isNull();
        assertThat(line.quantity().numImages()).isEqualTo(3L);
        assertThat(executor.rateLines("{\"model\":\"nano-banana-pro\"}").getFirst().quantity().numImages())
                .isEqualTo(1L);
        assertThat(executor.rateLines("{\"model\":\"nano-banana\"}").getFirst().quantity().numImages()).isEqualTo(1L);
    }

    @Test
    void aConfigWithoutAUsableModelOrProviderHasNoLinesSoItFallsBackToTheTypePrice() {
        ImageGenStepExecutor executor = fixtures.executor();
        when(fixtures.images.providerOf("nano-banana-2")).thenReturn(Optional.empty());

        assertThat(executor.rateLines(null)).isEmpty();
        assertThat(executor.rateLines("{}")).isEmpty();
        assertThat(executor.rateLines("{\"model\":\"dall-e\"}")).isEmpty();
        assertThat(executor.rateLines("{\"model\":\"nano-banana-2\"}")).isEmpty();
    }

    @Test
    void aRegistryWithTheExecutorKnowsTheTypeAndListsItAsReadingOutputInputs() {
        StepExecutorRegistry registry = new StepExecutorRegistry(List.of(new EchoStepExecutor(), fixtures.executor()));

        assertThat(registry.knownTypes()).contains("image.gen");
        assertThat(registry.outputInputTypes()).containsExactly("image.gen");
        assertThat(registry.isRemote("image.gen")).isFalse();
        assertThat(registry.usesStoredInput("image.gen")).isFalse();
    }

    /** A stand-in for the object store's no-such-key error, which the workflow module cannot name. */
    private static final class NoSuchKeyException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
