package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.FilmFrame;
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

    private static boolean wide(byte[] bytes) {
        return OpeningPicture.usable(bytes, FilmFrame.LANDSCAPE);
    }

    @Test
    void aPictureWithinSixPercentOfTheClipsShapeFits() throws IOException {
        assertThat(wide(png(1536, 864, BufferedImage.TYPE_INT_RGB, 0))).isTrue();
        assertThat(wide(png(165, 100, BufferedImage.TYPE_INT_RGB, 0))).isTrue();
        assertThat(wide(png(160, 90, BufferedImage.TYPE_INT_ARGB, 0xFF000000)))
                .as("an alpha channel that hides nothing").isTrue();
    }

    @Test
    void anUprightFilmTakesAnUprightPictureAndAWideOneDoesNot() throws IOException {
        byte[] upright = png(768, 1344, BufferedImage.TYPE_INT_RGB, 0);
        byte[] landscape = png(1344, 768, BufferedImage.TYPE_INT_RGB, 0);

        assertThat(OpeningPicture.usable(upright, FilmFrame.PORTRAIT)).isTrue();
        assertThat(OpeningPicture.usable(upright, FilmFrame.LANDSCAPE)).isFalse();
        assertThat(OpeningPicture.usable(landscape, FilmFrame.LANDSCAPE)).isTrue();
        assertThat(OpeningPicture.usable(landscape, FilmFrame.PORTRAIT)).isFalse();
    }

    @Test
    void anotherShapeTransparencyOrAnUnreadableFileDoesNot() throws IOException {
        assertThat(wide(png(100, 100, BufferedImage.TYPE_INT_RGB, 0))).isFalse();
        assertThat(wide(png(150, 100, BufferedImage.TYPE_INT_RGB, 0))).isFalse();
        assertThat(wide(png(160, 90, BufferedImage.TYPE_INT_ARGB, 0x80000000))).isFalse();
        assertThat(wide("not a picture".getBytes(StandardCharsets.UTF_8))).isFalse();
    }

    @Test
    void aFormatThisServerCannotReadIsLeftToTheWorker() {
        assertThat(wide("RIFF....WEBPVP8 ".getBytes(StandardCharsets.UTF_8))).isTrue();
    }
}
