package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class OpeningPictureTest {

    private static byte[] png(int width, int height, int type, int firstPixel) throws IOException {
        BufferedImage image = new BufferedImage(width, height, type);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, 0xFF336699);
            }
        }
        image.setRGB(0, 0, firstPixel);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    void aPictureWithinSixPercentOfTheClipsShapeFits() throws IOException {
        assertThat(OpeningPicture.usable(png(1536, 864, BufferedImage.TYPE_INT_RGB, 0))).isTrue();
        assertThat(OpeningPicture.usable(png(165, 100, BufferedImage.TYPE_INT_RGB, 0))).isTrue();
        assertThat(OpeningPicture.usable(png(160, 90, BufferedImage.TYPE_INT_ARGB, 0xFF000000)))
                .as("an alpha channel that hides nothing").isTrue();
    }

    @Test
    void anotherShapeTransparencyOrAnUnreadableFileDoesNot() throws IOException {
        assertThat(OpeningPicture.usable(png(100, 100, BufferedImage.TYPE_INT_RGB, 0))).isFalse();
        assertThat(OpeningPicture.usable(png(150, 100, BufferedImage.TYPE_INT_RGB, 0))).isFalse();
        assertThat(OpeningPicture.usable(png(160, 90, BufferedImage.TYPE_INT_ARGB, 0x80000000))).isFalse();
        assertThat(OpeningPicture.usable("not a picture".getBytes(StandardCharsets.UTF_8))).isFalse();
    }

    @Test
    void aFormatThisServerCannotReadIsLeftToTheWorker() {
        assertThat(OpeningPicture.usable("RIFF....WEBPVP8 ".getBytes(StandardCharsets.UTF_8))).isTrue();
    }
}
