package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.shared.web.QrSvg;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class TransferCodesTest {

    @Test
    void aCodeIsFcAndTenCharactersOfTheUnambiguousAlphabet() {
        for (int draw = 0; draw < 1000; draw++) {
            assertThat(TransferCodes.next()).hasSize(12).matches("FC[2-9A-HJ-NP-Z]{10}");
        }
    }

    @Test
    void manyDrawsAreDistinctAndUseTheWholeAlphabet() {
        Set<String> codes = new HashSet<>();
        Set<Character> characters = new HashSet<>();
        for (int draw = 0; draw < 10_000; draw++) {
            String code = TransferCodes.next();
            codes.add(code);
            code.substring(2).chars().forEach(c -> characters.add((char) c));
        }

        assertThat(codes).hasSize(10_000);
        assertThat(characters).hasSize(32);
    }

    @Test
    void theDrawnCodeOfAnOrderHoldsItsAmountAndTransferCode() throws Exception {
        String code = TransferCodes.next();
        String payload = VietQrPayload.build("999999", "0000000000", 300_000L, code);

        String decoded = decode(QrSvg.dataUrl(payload));

        assertThat(decoded).isEqualTo(payload)
                .contains("0006999999").contains("01100000000000")
                .contains("5406300000").contains("0812" + code);
    }

    private static String decode(String dataUrl) throws Exception {
        String svg = new String(Base64.getDecoder().decode(dataUrl.substring(dataUrl.indexOf(',') + 1)),
                StandardCharsets.UTF_8);
        Matcher size = Pattern.compile("viewBox=\"0 0 (\\d+) ").matcher(svg);
        assertThat(size.find()).isTrue();
        int modules = Integer.parseInt(size.group(1));
        int scale = 4;
        int[] pixels = new int[modules * scale * modules * scale];
        Arrays.fill(pixels, 0xFFFFFF);
        Matcher run = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1").matcher(svg);
        while (run.find()) {
            int x = Integer.parseInt(run.group(1)) * scale;
            int y = Integer.parseInt(run.group(2)) * scale;
            int width = Integer.parseInt(run.group(3)) * scale;
            for (int row = y; row < y + scale; row++) {
                Arrays.fill(pixels, row * modules * scale + x, row * modules * scale + x + width, 0);
            }
        }
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(
                new RGBLuminanceSource(modules * scale, modules * scale, pixels)));
        return new QRCodeReader().decode(bitmap).getText();
    }
}
