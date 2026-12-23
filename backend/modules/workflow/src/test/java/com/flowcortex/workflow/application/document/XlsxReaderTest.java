package com.flowcortex.workflow.application.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.xml.sax.SAXException;

/** The bounds of {@link XlsxReader} on hostile workbooks; what a normal one gives is tested with the step. */
class XlsxReaderTest {

    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String PACKAGE = "http://schemas.openxmlformats.org/package/2006/";
    private static final String TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.";
    private static final String ONE_CELL = "<row r=\"1\"><c r=\"A1\" s=\"1\"><v>7</v></c></row>";

    private static String relation(int id, String type, String target) {
        return "<Relationship Id=\"r" + id + "\" Type=\"" + OFFICE + "/" + type + "\" Target=\"" + target + "\"/>";
    }

    private static String relations(String... relations) {
        return "<Relationships xmlns=\"" + PACKAGE + "relationships\">" + String.join("", relations)
                + "</Relationships>";
    }

    private static String override(String part, String type) {
        return "<Override PartName=\"" + part + "\" ContentType=\"" + TYPE + type + "+xml\"/>";
    }

    /** A workbook of {@code sheets} sheets that all show one part, whose rows are {@code rows}. */
    private static byte[] workbook(int sheets, String rows, String styles) throws IOException {
        return workbook(sheets, rows, styles, "S");
    }

    private static byte[] workbook(int sheets, String rows, String styles, String name) throws IOException {
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < sheets; i++) {
            names.append("<sheet name=\"").append(name).append(i).append("\" sheetId=\"").append(i + 1).append("\" r:id=\"r1\"/>");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", "<Types xmlns=\"" + PACKAGE + "content-types\"><Default Extension=\"rels\" "
                + "ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + override("/xl/workbook.xml", "sheet.main") + override("/xl/styles.xml", "styles")
                + override("/xl/worksheets/sheet1.xml", "worksheet") + "</Types>");
        parts.put("_rels/.rels", relations(relation(1, "officeDocument", "xl/workbook.xml")));
        parts.put("xl/_rels/workbook.xml.rels", relations(relation(1, "worksheet", "worksheets/sheet1.xml"),
                relation(2, "styles", "/xl/styles.xml")));
        parts.put("xl/workbook.xml", "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"" + OFFICE + "\"><sheets>" + names
                + "</sheets></workbook>");
        parts.put("xl/styles.xml", styles);
        parts.put("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + MAIN + "\"><sheetData>" + rows
                + "</sheetData></worksheet>");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            // Uncompressed, so no check of the compression ratio stands in for the limits under test.
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static String styles(int count) {
        return "<styleSheet xmlns=\"" + MAIN + "\"><cellXfs>" + "<xf numFmtId=\"0\"/>".repeat(count)
                + "</cellXfs></styleSheet>";
    }

    @Test
    void theStylesAreParsedOnceHoweverManySheetsThereAre() throws IOException {
        byte[] bytes = workbook(900, ONE_CELL, styles(90_000));

        XlsxReader.Result read = assertTimeoutPreemptively(Duration.ofSeconds(15), () -> XlsxReader.read(bytes));

        assertThat(read.sheets()).hasSize(900);
        assertThat(read.sheets().getLast().rows().getFirst()).containsExactly("7");
    }

    @Test
    void theOneDeadlineCoversEveryPart() throws IOException {
        byte[] bytes = workbook(50, ONE_CELL, styles(2));
        AtomicLong clock = new AtomicLong();

        assertThat(XlsxReader.read(bytes, () -> clock.addAndGet(1_000)).sheets()).hasSize(50);
        assertThatThrownBy(() -> XlsxReader.read(bytes, () -> clock.addAndGet(Duration.ofMillis(200).toNanos())))
                .isInstanceOf(IOException.class).hasMessage("reading took too long");
    }

    @Test
    void aPartNamedManyTimesCountsEveryTime() throws IOException {
        byte[] bytes = workbook(900, "<row r=\"1\"/>".repeat(10_000), styles(2));

        assertThatThrownBy(() -> XlsxReader.read(bytes)).isInstanceOf(IOException.class)
                .hasMessage("parsed data passed the cap");
    }

    @Test
    void stylesAndNestingThatWouldFillTheMemoryAreRefused() throws IOException {
        byte[] styled = workbook(1, ONE_CELL, styles(XlsxReader.MAX_STYLES_BYTES / 10));
        byte[] nested = workbook(1, "<a>".repeat(200) + "</a>".repeat(200), styles(2));

        assertThatThrownBy(() -> XlsxReader.read(styled)).hasMessage("too many styles");
        assertThatThrownBy(() -> XlsxReader.read(nested)).isInstanceOf(IOException.class)
                .hasRootCauseInstanceOf(SAXException.class);
    }

    @Test
    void aLongSheetNameCountsAgainstTheCharactersThatAreKept() throws IOException {
        byte[] bytes = workbook(900, ONE_CELL, styles(2), "n".repeat(1_000));

        XlsxReader.Result read = XlsxReader.read(bytes);

        assertThat(read.truncated()).isTrue();
        assertThat(read.sheets()).hasSizeLessThan(200);
    }
}
