package com.flowcortex.profile.application;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.profile.api.ProfileAvatars;
import com.flowcortex.profile.domain.ProfileImage;
import com.flowcortex.profile.domain.ProfileImage.Slot;
import com.flowcortex.profile.infrastructure.ProfileImageRepository;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class ProfileAvatarsImpl implements ProfileAvatars {

    private static final Logger LOG = LoggerFactory.getLogger(ProfileAvatarsImpl.class);

    private final ProfileImageRepository images;
    private final MediaJobs mediaJobs;
    private final String mediaBucket;

    ProfileAvatarsImpl(ProfileImageRepository images, MediaJobs mediaJobs,
            @Value("${flowcortex.media.s3.bucket}") String mediaBucket) {
        this.images = images;
        this.mediaJobs = mediaJobs;
        this.mediaBucket = mediaBucket;
    }

    @Override
    public Set<UUID> present(Collection<UUID> userIds) {
        return images.findOwnersWithCurrent(userIds, Slot.AVATAR);
    }

    @Override
    public Optional<Avatar> open(UUID userId) {
        Optional<ProfileImage> current = images.findCurrent(userId, Slot.AVATAR);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        ProfileImage image = current.get();
        try {
            return Optional.of(new Avatar(image.mimeType(), image.bytes(),
                    mediaJobs.openDownloadable(mediaBucket, image.objectKey())));
        } catch (MediaStoreUnavailableException e) {
            LOG.warn("profile.image outcome=open_failed id={} error={}", image.id(), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
