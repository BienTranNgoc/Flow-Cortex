package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;

class PdfTextExtractorTest {

    private static byte[] save(PDDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.save(out);
        return out.toByteArray();
    }

    private static void writeText(PDDocument document, PDPage page, String text) throws IOException {
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
            stream.beginText();
            stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            stream.newLineAtOffset(100, 700);
            stream.showText(text);
            stream.endText();
        }
    }

    private static byte[] onePagePdf(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            writeText(document, page, text);
            return save(document);
        }
    }

    @Test
    void extractsTextFromGeneratedPdf() throws IOException {
        String extracted = PdfTextExtractor.extract(onePagePdf("Nguyen Van An - Java Developer"));
        assertThat(extracted).contains("Nguyen Van An - Java Developer");
    }

    @Test
    void aMultiPagePdfSeparatesPagesWithLineFeedsOnly() throws IOException {
        byte[] pdf;
        try (PDDocument document = new PDDocument()) {
            for (int i = 1; i <= 3; i++) {
                PDPage page = new PDPage();
                document.addPage(page);
                writeText(document, page, "page-" + i);
            }
            pdf = save(document);
        }

        String extracted = PdfTextExtractor.extract(pdf);

        assertThat(extracted).doesNotContain("\r");
        assertThat(extracted).contains("page-1\npage-2\npage-3");
    }

    @Test
    void emptyBytesReturnsEmpty() throws IOException {
        assertThat(PdfTextExtractor.extract(new byte[0])).isEmpty();
        assertThat(PdfTextExtractor.extract(null)).isEmpty();
    }

    @Test
    void aPageTreeBombIsRefusedBeforeAnyTextIsRead() throws IOException {
        byte[] bomb;
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < 1_000; i++) {
                PDPage page = new PDPage();
                document.addPage(page);
                writeText(document, page, "page " + i);
            }
            bomb = save(document);
        }

        PdfTextExtractor.ExtractedPdf extracted = PdfTextExtractor.extractWithMeta(bomb, Duration.ofSeconds(-1));

        assertThat(extracted.pageCount()).isEqualTo(1_000);
        assertThat(extracted.text()).isEmpty();
    }

    @Test
    void aSmallFileThatInflatesIntoMillionsOfOperatorsIsStoppedByTheDeadline() throws IOException {
        byte[] bomb;
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            COSStream content = document.getDocument().createCOSStream();
            try (OutputStream out = content.createOutputStream(COSName.FLATE_DECODE)) {
                byte[] chunk = "q Q ".repeat(256 * 1024).getBytes(StandardCharsets.US_ASCII);
                for (int i = 0; i < 40; i++) {
                    out.write(chunk);
                }
            }
            page.setContents(new PDStream(content));
            bomb = save(document);
        }
        assertThat(bomb.length).isLessThan(1024 * 1024);

        assertThatThrownBy(() -> PdfTextExtractor.extractWithMeta(bomb, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("deadline");
    }

    @Test
    void extractionPastTheDeadlineIsRefused() throws IOException {
        byte[] pdf = onePagePdf("Nguyen Van An - Java Developer");

        assertThatThrownBy(() -> PdfTextExtractor.extractWithMeta(pdf, Duration.ofSeconds(-1)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("deadline");
    }

    @Test
    void bytesThatAreNotAPdfAreAnIoError() {
        assertThatThrownBy(() -> PdfTextExtractor.extractWithMeta("not a pdf".getBytes()))
                .isInstanceOf(IOException.class);
    }

    @Test
    void encryptedPdfThatDisallowsExtractionIsRefused() throws IOException {
        byte[] encrypted;
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            writeText(document, page, "Secret CV");
            AccessPermission ap = new AccessPermission();
            ap.setCanExtractContent(false);
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "", ap);
            document.protect(policy);
            encrypted = save(document);
        }

        assertThatThrownBy(() -> PdfTextExtractor.extractWithMeta(encrypted))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("does not allow text extraction");
    }

    @Test
    void stopsAtTextCapWithoutError() throws IOException {
        byte[] hugeTextPdf;
        try (PDDocument document = new PDDocument()) {
            String chunk = "A".repeat(3_500);
            for (int p = 0; p < 3; p++) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 8);
                    stream.setLeading(10);
                    stream.newLineAtOffset(10, 700);
                    for (int i = 0; i < 12; i++) {
                        stream.showText(chunk);
                        stream.newLine();
                    }
                    stream.endText();
                }
            }
            hugeTextPdf = save(document);
        }

        PdfTextExtractor.ExtractedPdf extracted = PdfTextExtractor.extractWithMeta(hugeTextPdf);
        assertThat(extracted.text().length())
                .isGreaterThan(99_000)
                .isLessThanOrEqualTo(PdfTextExtractor.MAX_TEXT_CHARS);
        assertThat(extracted.pageCount()).isEqualTo(3);
    }

    @Test
    void refusesPageExceedingGlyphLimit() throws IOException {
        byte[] glyphBomb;
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            String chunk = "B".repeat(50_001);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 4);
                stream.newLineAtOffset(10, 700);
                for (int i = 0; i < 4; i++) {
                    stream.showText(chunk);
                }
                stream.endText();
            }
            glyphBomb = save(document);
        }

        assertThatThrownBy(() -> PdfTextExtractor.extractWithMeta(glyphBomb))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("too many glyphs");
    }
}
