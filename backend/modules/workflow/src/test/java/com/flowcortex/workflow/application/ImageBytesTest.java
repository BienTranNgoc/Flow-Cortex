package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** An image is judged by its first bytes, never by a name or a reported type. */
class ImageBytesTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 1, 2, 3, 4, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Test
    void aPngJpegAndWebpAreRecognisedWithTheirExtensions() {
        assertThat(ImageBytes.mediaTypeOf(PNG)).contains("image/png");
        assertThat(ImageBytes.mediaTypeOf(JPEG)).contains("image/jpeg");
        assertThat(ImageBytes.mediaTypeOf(WEBP)).contains("image/webp");
        assertThat(ImageBytes.extensionOf("image/png")).isEqualTo("png");
        assertThat(ImageBytes.extensionOf("image/jpeg")).isEqualTo("jpg");
        assertThat(ImageBytes.extensionOf("image/webp")).isEqualTo("webp");
    }

    @Test
    void htmlAPdfAndAWaveContainerAreNotImages() {
        assertThat(ImageBytes.mediaTypeOf("<html><body>nope</body></html>".getBytes(StandardCharsets.UTF_8)))
                .isEmpty();
        assertThat(ImageBytes.mediaTypeOf("%PDF-1.7 ....".getBytes(StandardCharsets.UTF_8))).isEmpty();
        byte[] wave = WEBP.clone();
        wave[8] = 'W';
        wave[9] = 'A';
        wave[10] = 'V';
        wave[11] = 'E';
        assertThat(ImageBytes.mediaTypeOf(wave)).isEmpty();
    }

    @Test
    void emptyNullAndTruncatedBytesAreNotImages() {
        assertThat(ImageBytes.mediaTypeOf(new byte[0])).isEmpty();
        assertThat(ImageBytes.mediaTypeOf(null)).isEmpty();
        assertThat(ImageBytes.mediaTypeOf(Arrays.copyOf(PNG, 4))).isEmpty();
        assertThat(ImageBytes.mediaTypeOf(Arrays.copyOf(WEBP, 10))).isEmpty();
    }

    @Test
    void anImageOfExactlyTenMiBIsKeptAndOneByteMoreIsNot() {
        byte[] atLimit = Arrays.copyOf(JPEG, ImageBytes.MAX_BYTES);
        byte[] over = Arrays.copyOf(JPEG, ImageBytes.MAX_BYTES + 1);

        assertThat(ImageBytes.mediaTypeOf(atLimit)).contains("image/jpeg");
        assertThat(ImageBytes.mediaTypeOf(over)).isEmpty();
    }
}
