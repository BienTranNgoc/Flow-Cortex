package com.flowcortex.film.application;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Whether a clip can open on a scene picture, asked while the picture can still be drawn again. The rule is the video
 * worker's: the clip's shape within 6 percent, nothing transparent, readable.
 */
final class OpeningPicture {

    /** The size of a 16:9 clip at 720p. */
    private static final double CLIP_RATIO = 1344.0 / 768;
    private static final double TOLERANCE = 0.06;
    private static final long MAX_PIXELS = 25_000_000L;

    private OpeningPicture() {
    }

    static boolean usable(byte[] bytes) {
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                // shortcut: this server reads no WebP, so such a picture is left to the worker; read it here too once
                // a picture model that answers WebP draws films.
                return webp(bytes);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                long width = reader.getWidth(0);
                long height = reader.getHeight(0);
                return width * height <= MAX_PIXELS
                        && Math.abs((double) width / height / CLIP_RATIO - 1) <= TOLERANCE
                        && opaque(reader.read(0));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }

    private static boolean opaque(BufferedImage image) {
        if (!image.getColorModel().hasAlpha()) {
            return true;
        }
        int width = image.getWidth();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int argb : image.getRGB(0, y, width, 1, null, 0, width)) {
                if (argb >>> 24 != 0xFF) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean webp(byte[] bytes) {
        String head = new String(bytes, 0, Math.min(bytes.length, 12), StandardCharsets.ISO_8859_1);
        return head.length() == 12 && head.startsWith("RIFF") && head.endsWith("WEBP");
    }
}
