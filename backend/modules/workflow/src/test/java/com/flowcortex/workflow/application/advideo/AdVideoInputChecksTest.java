package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.ImageInspection;
import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.api.AdVideoDraft;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdVideoInputChecksTest {
    @Test
    void anUploadedMcPhotoIsRefusedWhileUploadIsOffBeforeAnyImageIsRead() {
        MediaJobs media = mock(MediaJobs.class);
        ImageInspection inspection = mock(ImageInspection.class);
        when(media.isEnabled()).thenReturn(true);
        var checks = new AdVideoInputChecks(media, inspection, true, true, true, false, false);

        assertThatThrownBy(() -> checks.check(UUID.randomUUID(), mock(AdVideoDraft.class),
                List.of(UUID.randomUUID()), UUID.randomUUID(), null))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(error -> assertThat(((LocalizedStatusException) error).getStatusCode().value())
                        .isEqualTo(400));

        verify(media, never()).inspectRunImage(any(), any());
        verifyNoInteractions(inspection);
    }

    @Test
    void aFilmIsRefusedWhileItsSwitchIsOffBeforeAnyImageIsRead() {
        MediaJobs media = mock(MediaJobs.class);
        ImageInspection inspection = mock(ImageInspection.class);
        when(media.isEnabled()).thenReturn(true);
        var checks = new AdVideoInputChecks(media, inspection, true, true, true, true, false);
        AdVideoDraft film = AdVideoDraft.of("Lamp", "A desk lamp", null, null, null, "16:9", "film-v1", null, null,
                null, null, null, false, List.of("The lamp on a desk", "The lamp lights up", "A hand turns it off"));

        assertThatThrownBy(() -> checks.check(UUID.randomUUID(), film, List.of(UUID.randomUUID()), null, null))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(error -> assertThat(((LocalizedStatusException) error).getStatusCode().value())
                        .isEqualTo(400));

        verify(media, never()).inspectRunImage(any(), any());
        verifyNoInteractions(inspection);
    }

    @Test
    void sameBytesInDifferentRolesBlockBeforeCallingAi() {
        MediaJobs media = mock(MediaJobs.class);
        ImageInspection inspection = mock(ImageInspection.class);
        UUID owner = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        UUID mc = UUID.randomUUID();
        var image = new CheckedUploadImage("image/jpeg", new byte[]{1}, "same-original-content");
        when(media.isEnabled()).thenReturn(true);
        when(media.inspectRunImage(owner, product)).thenReturn(image);
        when(media.inspectRunImage(owner, mc)).thenReturn(image);
        var result = new AdVideoInputChecks(media, inspection)
                .check(owner, mock(AdVideoDraft.class), List.of(product), mc, null);
        assertThat(result.status()).isEqualTo("blocked");
        assertThat(result.issues()).containsExactly(new AdVideoInputChecks.Issue("mc", "duplicate_image", "product_1"));
        verifyNoInteractions(inspection);
    }

    @Test
    void eachRefusalNamesItsOwnIssue() {
        MediaJobs media = mock(MediaJobs.class);
        ImageInspection inspection = mock(ImageInspection.class);
        UUID owner = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        UUID tooLarge = UUID.randomUUID();
        UUID invalid = UUID.randomUUID();
        when(media.isEnabled()).thenReturn(true);
        when(media.inspectRunImage(owner, expired)).thenThrow(refusal("upload.again"));
        when(media.inspectRunImage(owner, tooLarge)).thenThrow(refusal("upload.imageTooLarge"));
        when(media.inspectRunImage(owner, invalid)).thenThrow(refusal("upload.invalidImage"));

        var result = new AdVideoInputChecks(media, inspection)
                .check(owner, mock(AdVideoDraft.class), List.of(expired, tooLarge), null, invalid);

        assertThat(result.status()).isEqualTo("blocked");
        assertThat(result.issues()).containsExactly(
                new AdVideoInputChecks.Issue("product_1", "expired_image", null),
                new AdVideoInputChecks.Issue("product_2", "image_too_large", null),
                new AdVideoInputChecks.Issue("background", "invalid_image", null));
        verifyNoInteractions(inspection);
    }

    private static UploadRejectedException refusal(String code) {
        return new UploadRejectedException("uploadIds", new LocalizedMessage(code));
    }
}
