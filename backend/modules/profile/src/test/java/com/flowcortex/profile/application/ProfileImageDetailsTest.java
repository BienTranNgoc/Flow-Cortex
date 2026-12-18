package com.flowcortex.profile.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.profile.domain.ProfileImage.Role;
import com.flowcortex.profile.domain.ProfileImage.Slot;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProfileImageDetailsTest {

    @Test
    void profileImageViewToStringRedactsUrl() {
        ProfileImageView view = new ProfileImageView(
                UUID.randomUUID(), "https://signed.example.com/secret-token", Instant.EPOCH, 128, 128);

        assertThat(view.toString())
                .contains("url=<redacted>")
                .doesNotContain("secret-token");
    }

    @Test
    void roleWireNamesAreLowercase() {
        assertThat(Role.ORIGINAL.wire()).isEqualTo("original");
        assertThat(Role.CURRENT.wire()).isEqualTo("current");
    }

    @Test
    void avatarRejectsHeightBelowMinEvenWhenWidthAtMin() {
        assertThat(ProfileImageRules.fits(Slot.AVATAR, 64, 63)).isFalse();
    }
}
