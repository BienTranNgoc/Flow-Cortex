package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.ImageInspection;
import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.AdVideoDraft;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdVideoInputChecksTest {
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
}
