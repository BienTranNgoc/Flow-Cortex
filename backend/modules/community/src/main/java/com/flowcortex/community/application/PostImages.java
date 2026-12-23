package com.flowcortex.community.application;

import com.flowcortex.community.infrastructure.PostRepository.PostImage;
import com.flowcortex.media.api.KeptImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The files behind a post's images. They come in through the profile-image upload, which strips the metadata and
 * keeps a copy that expires unless it is confirmed. The key names no member: readers get it inside a signed link.
 */
@Component
class PostImages {

    private static final Logger LOG = LoggerFactory.getLogger(PostImages.class);
    private static final Map<String, String> EXTENSION_OF_TYPE = Map.of(
            "image/png", "png", "image/jpeg", "jpg", "image/webp", "webp");

    private final MediaJobs mediaJobs;
    private final String mediaBucket;

    PostImages(MediaJobs mediaJobs, @Value("${flowcortex.media.s3.bucket}") String mediaBucket) {
        this.mediaJobs = mediaJobs;
        this.mediaBucket = mediaBucket;
    }

    /**
     * Call it outside any transaction, then {@link #confirm} before the write that records the images.
     * @throws UnprocessableEntityException {@code COMMUNITY_IMAGE_REFUSED} for an upload that is missing, another
     *         member's or not an image
     */
    List<PostImage> keep(UUID ownerId, UUID postId, List<UUID> uploadIds) {
        List<PostImage> kept = new ArrayList<>();
        try {
            for (UUID uploadId : uploadIds) {
                UUID id = UUID.randomUUID();
                KeptImage image = mediaJobs.keepProfileImage(ownerId, uploadId, "profile/community/" + id);
                kept.add(new PostImage(id, postId, image.objectKey(), image.contentType(), image.width(),
                        image.height()));
            }
        } catch (UploadRejectedException e) {
            throw new UnprocessableEntityException(e.detail(), "COMMUNITY_IMAGE_REFUSED");
        }
        return kept;
    }

    /**
     * Earlier than the media port asks for: a crash before the write leaves an unused file, where confirming after it
     * could leave a post whose image expires. Throws when an image cannot be kept; {@link #release} them all then.
     */
    void confirm(List<PostImage> images) {
        if (!images.isEmpty()) {
            mediaJobs.confirmProfileImages(keys(images));
        }
    }

    /** Never throws: no post shows the images any more, and a leftover object costs storage only. */
    void release(List<PostImage> images) {
        if (images.isEmpty()) {
            return;
        }
        try {
            mediaJobs.releaseProfileImages(keys(images));
        } catch (RuntimeException e) {
            LOG.warn("community.image outcome=release_failed post={} count={} error={}", images.getFirst().postId(),
                    images.size(), e.getClass().getSimpleName());
        }
    }

    String url(PostImage image) {
        String extension = EXTENSION_OF_TYPE.getOrDefault(image.mimeType(), "img");
        return mediaJobs.presignedGet(mediaBucket, image.objectKey(), "post-" + image.id() + "." + extension).url();
    }

    private static List<String> keys(List<PostImage> images) {
        return images.stream().map(PostImage::objectKey).toList();
    }
}
