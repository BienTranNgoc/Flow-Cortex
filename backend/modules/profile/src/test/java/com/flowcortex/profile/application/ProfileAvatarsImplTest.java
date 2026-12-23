package com.flowcortex.profile.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.profile.domain.ProfileImage;
import com.flowcortex.profile.domain.ProfileImage.Role;
import com.flowcortex.profile.domain.ProfileImage.Slot;
import com.flowcortex.profile.infrastructure.ProfileImageRepository;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProfileAvatarsImplTest {

    private final ProfileImageRepository images = mock(ProfileImageRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final ProfileAvatarsImpl avatars = new ProfileAvatarsImpl(images, mediaJobs, "media");
    private final UUID member = UUID.randomUUID();

    @Test
    void anAvatarIsHandedOverAsItsBytes() {
        InputStream content = new ByteArrayInputStream(new byte[] {1});
        hasAvatar();
        when(mediaJobs.openDownloadable("media", "key")).thenReturn(content);

        assertThat(avatars.open(member)).hasValueSatisfying(avatar -> {
            assertThat(avatar.contentType()).isEqualTo("image/png");
            assertThat(avatar.bytes()).isEqualTo(1);
            assertThat(avatar.content()).isSameAs(content);
        });
    }

    @Test
    void aMissingImageAndASilentStoreBothMeanNoAvatar() {
        when(images.findCurrent(member, Slot.AVATAR)).thenReturn(Optional.empty());
        assertThat(avatars.open(member)).isEmpty();

        hasAvatar();
        when(mediaJobs.openDownloadable("media", "key"))
                .thenThrow(new MediaStoreUnavailableException("down", new IllegalStateException()));
        assertThat(avatars.open(member)).isEmpty();
    }

    @Test
    void presenceIsAboutTheAvatarSlot() {
        Set<UUID> asked = Set.of(member, UUID.randomUUID());
        when(images.findOwnersWithCurrent(asked, Slot.AVATAR)).thenReturn(Set.of(member));

        assertThat(avatars.present(asked)).containsExactly(member);
    }

    private void hasAvatar() {
        when(images.findCurrent(member, Slot.AVATAR)).thenReturn(Optional.of(new ProfileImage(UUID.randomUUID(), member,
                Slot.AVATAR, Role.CURRENT, "key", "image/png", 1, 1, 1L, Instant.EPOCH)));
    }
}
