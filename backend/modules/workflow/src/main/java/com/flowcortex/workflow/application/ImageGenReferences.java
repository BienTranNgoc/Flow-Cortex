package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the reference images of an {@code image.gen} step: the object references its run recorded for the step's
 * {@code outputInputs}, in entry order. Only objects of the run's own prefix in the media bucket are read, each is
 * judged by its first bytes, and no message or log line names an object.
 */
final class ImageGenReferences {

    private static final Logger LOG = LoggerFactory.getLogger(ImageGenReferences.class);
    private static final TypeReference<List<MediaJobInput>> INPUTS = new TypeReference<>() { };
    private static final String MISSING_OBJECT = "NoSuchKeyException";

    private final ObjectMapper json = new ObjectMapper();
    private final MediaJobs media;

    ImageGenReferences(MediaJobs media) {
        this.media = media;
    }

    /**
     * @param storedInput the JSON list of {@code {key, bucket, objectKey}} the engine built, or {@code null}
     * @param totalLimit  the most all images may weigh together, in bytes
     * @throws StepFailedException {@code input_rejected} for a reference that is not an acceptable image,
     *     {@code store_unavailable} when the store fails
     */
    List<ReferenceImage> read(UUID runId, String storedInput, long totalLimit) {
        List<MediaJobInput> inputs = parse(storedInput);
        String runPrefix = "runs/" + runId + "/";
        List<ReferenceImage> images = new ArrayList<>();
        long total = 0;
        for (MediaJobInput input : inputs) {
            if (!MediaJob.isBelow(runPrefix, input.objectKey())) {
                throw ImageGenOutcomes.inputRejected("A reference image is not a file of this run");
            }
            byte[] bytes = load(input);
            total += bytes.length;
            if (total > totalLimit) {
                throw ImageGenOutcomes.inputRejected("The reference images are too large together");
            }
            String mediaType = ImageBytes.mediaTypeOf(bytes)
                    .orElseThrow(() -> ImageGenOutcomes.inputRejected(
                            "A reference image is not a PNG, JPEG or WebP picture"));
            images.add(new ReferenceImage(bytes, mediaType));
        }
        return images;
    }

    private List<MediaJobInput> parse(String storedInput) {
        if (storedInput == null || storedInput.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(storedInput, INPUTS);
        } catch (JsonProcessingException e) {
            throw ImageGenOutcomes.inputRejected("The reference images could not be read");
        }
    }

    /** At most one byte over the per-image limit is read, which is enough to refuse an oversized object. */
    private byte[] load(MediaJobInput input) {
        try (InputStream in = media.openDownloadable(input.bucket(), input.objectKey())) {
            byte[] bytes = in.readNBytes(ImageBytes.MAX_BYTES + 1);
            if (bytes.length > ImageBytes.MAX_BYTES) {
                throw ImageGenOutcomes.inputRejected("A reference image is over 10 MB");
            }
            return bytes;
        } catch (IllegalArgumentException e) {
            throw ImageGenOutcomes.inputRejected("A reference image is not in the place a step can read");
        } catch (MediaStoreUnavailableException e) {
            if (isMissing(e)) {
                throw ImageGenOutcomes.inputRejected("A reference image is missing");
            }
            LOG.warn("Reference image not served by the store: {}", e.getClass().getSimpleName());
            throw ImageGenOutcomes.storeUnavailable();
        } catch (IOException e) {
            LOG.warn("Reference image not read from the store: {}", e.getClass().getSimpleName());
            throw ImageGenOutcomes.storeUnavailable();
        }
    }

    /** The store reports an absent key as a no-such-key error somewhere in the cause chain. */
    private static boolean isMissing(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (MISSING_OBJECT.equals(cause.getClass().getSimpleName())) {
                return true;
            }
        }
        return false;
    }
}
