package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PassportQrTest {

    private static final String PREFIX = "data:image/svg+xml;base64,";
    private static final int SCALE = 8;

    @Test
    void theDrawnCodeDecodesToExactlyTheLink() throws Exception {
        String link = "https://demo-tunnel.example.com/p/AbC-_9xYz0123456789abc";

        String dataUrl = PassportQr.dataUrl(link);

        assertThat(dataUrl).startsWith(PREFIX);
        assertThat(decode(dataUrl)).isEqualTo(link);
    }

    /** Paints the SVG's dark runs, so what is read is the drawing rather than the matrix behind it. */
    static String decode(String dataUrl) throws Exception {
        String svg = new String(Base64.getDecoder().decode(dataUrl.substring(PREFIX.length())),
                StandardCharsets.UTF_8);
        Matcher box = Pattern.compile("viewBox=\"0 0 (\\d+) (\\d+)\"").matcher(svg);
        assertThat(box.find()).isTrue();
        int width = Integer.parseInt(box.group(1)) * SCALE;
        int height = Integer.parseInt(box.group(2)) * SCALE;
        int[] pixels = new int[width * height];
        Arrays.fill(pixels, 0xFFFFFF);
        Matcher run = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1h-\\3z").matcher(svg);
        while (run.find()) {
            int from = Integer.parseInt(run.group(1)) * SCALE;
            int to = from + Integer.parseInt(run.group(3)) * SCALE;
            int top = Integer.parseInt(run.group(2)) * SCALE;
            for (int y = top; y < top + SCALE; y++) {
                Arrays.fill(pixels, y * width + from, y * width + to, 0x000000);
            }
        }
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(
                new RGBLuminanceSource(width, height, pixels)))).getText();
    }
}
