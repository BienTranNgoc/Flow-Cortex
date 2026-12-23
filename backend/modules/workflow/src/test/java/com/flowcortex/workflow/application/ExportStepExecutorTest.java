package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.workflow.application.ExportStepExecutor.Format;
import com.flowcortex.workflow.application.document.XlsxReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The four export steps, each file read back with an independent reader. */
class ExportStepExecutorTest {

    private static final String TABLE = "[{\"Tên\":\"Phở bò\",\"Giá\":45000.5,\"Ghi chú\":\"=HYPERLINK(1)\"},"
            + "{\"Tên\":\"Bún, \\\"chả\\\"\",\"Giá\":-3,\"Ghi chú\":null}]";
    private static final String VIETNAMESE = "Tiếng Việt có dấu: ắ ằ ẳ ẵ ặ ế ề ể ễ ệ ố ồ ổ ỗ ộ ớ ờ ở ỡ ợ ứ ừ ử ữ ự đ Đ";

    private final MediaJobs media = mock(MediaJobs.class);
    private byte[] stored;

    @BeforeEach
    void theStoreKeepsTheBytes() {
        when(media.putStepOutput(any(), anyInt(), anyInt(), anyString(), anyString(), any())).thenAnswer(call -> {
            stored = call.getArgument(5);
            return new MediaOutput(call.getArgument(3), "flowcortex-media", "key", call.getArgument(4),
                    (long) stored.length, null);
        });
    }

    private StepContext context(String input, String config) {
        return new StepContext(UUID.randomUUID(), UUID.randomUUID(), 2, "export", (short) 1, input, config, null);
    }

    private String export(Format format, String input, String config) {
        return new ExportStepExecutor(format, media).execute(context(input, config));
    }

    private void assertFails(Format format, String input, String code) {
        assertThatThrownBy(() -> export(format, input, null)).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    private String pdfText() throws IOException {
        try (PDDocument pdf = Loader.loadPDF(stored)) {
            return new PDFTextStripper().getText(pdf);
        }
    }

    @Test
    void csvIsQuotedAndAFormulaIsNeutralisedWhileANegativeNumberStays() {
        String output = export(Format.CSV, TABLE, "{\"fileName\":\"Báo cáo tháng 5\"}");

        assertThat(output).contains("\"file\":\"Bao-cao-thang-5.csv\"");
        assertThat(new String(stored, StandardCharsets.UTF_8)).isEqualTo("\uFEFFTên,Giá,Ghi chú\r\n"
                + "Phở bò,45000.5,'=HYPERLINK(1)\r\n\"Bún, \"\"chả\"\"\",-3,\r\n");
    }

    @Test
    void everyFormulaSignIsNeutralisedInCsvHeadersAndCells() {
        export(Format.CSV, "[{\"@h\":\"+1\"},{\"@h\":\"-x\"},{\"@h\":\" =1\"},{\"@h\":\"@a\"},{\"@h\":\"\\t=1\"}]", null);

        assertThat(new String(stored, StandardCharsets.UTF_8))
                .isEqualTo("\uFEFF'@h\r\n'+1\r\n'-x\r\n' =1\r\n'@a\r\n'\t=1\r\n");
    }

    @Test
    void xlsxKeepsNumbersAsNumbersAndAFormulaAsQuotedText() throws IOException {
        export(Format.XLSX, "{\"rows\":" + TABLE + "}", "{\"sheetName\":\"Thực đơn/2026\"}");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(stored))) {
            assertThat(workbook.getSheetName(0)).isEqualTo("Thực đơn 2026");
            Row first = workbook.getSheetAt(0).getRow(1);
            assertThat(first.getCell(0).getStringCellValue()).isEqualTo("Phở bò");
            assertThat(first.getCell(1).getNumericCellValue()).isEqualTo(45000.5);
            Cell formula = first.getCell(2);
            assertThat(formula.getCellType()).isEqualTo(CellType.STRING);
            assertThat(formula.getStringCellValue()).isEqualTo("=HYPERLINK(1)");
            assertThat(formula.getCellStyle().getQuotePrefixed()).isTrue();
        }
        assertThat(XlsxReader.read(stored).sheets().getFirst().rows().get(2))
                .containsExactly("Bún, \"chả\"", "-3");
    }

    @Test
    void docxHoldsTheTitleTheMarkdownLinesAndNoMarks() throws IOException {
        export(Format.DOCX, "{\"text\":\"# Mở đầu\\n- ý **một**\\n\\n" + VIETNAMESE + "\"}", "{\"title\":\"Báo cáo\"}");

        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(stored))) {
            assertThat(document.getParagraphs()).extracting(p -> p.getText())
                    .containsExactly("Báo cáo", "Mở đầu", "• ý một", VIETNAMESE);
        }
    }

    @Test
    void docxDrawsATable() throws IOException {
        export(Format.DOCX, TABLE, null);

        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(stored))) {
            assertThat(document.getTables().getFirst().getRow(0).getCell(0).getText()).isEqualTo("Tên");
            assertThat(document.getTables().getFirst().getRow(1).getCell(1).getText()).isEqualTo("45000.5");
        }
    }

    @Test
    void pdfRendersVietnameseAndReplacesACharacterItsFontLacks() throws IOException {
        export(Format.PDF, "## Phần 1\n" + VIETNAMESE + "\nxong 🎉", "{\"title\":\"Báo cáo\"}");

        assertThat(pdfText()).contains("Báo cáo", "Phần 1", "Tiếng Việt có dấu: ắ ằ ẳ ẵ ặ ế ề ể ễ ệ", "xong ?");
    }

    @Test
    void pdfBreaksALongTableOverPagesAndRepeatsItsHeader() throws IOException {
        String rows = IntStream.range(0, 200).mapToObj(i -> "{\"Cột\":\"dòng " + i + "\",\"Dài\":\""
                + "chữ ".repeat(i == 5 ? 2_000 : 1) + "\"}").collect(Collectors.joining(",", "[", "]"));

        export(Format.PDF, rows, null);

        try (PDDocument pdf = Loader.loadPDF(stored)) {
            assertThat(pdf.getNumberOfPages()).isGreaterThan(3);
            PDFTextStripper last = new PDFTextStripper();
            last.setStartPage(pdf.getNumberOfPages());
            assertThat(last.getText(pdf)).contains("Cột", "dòng 199");
        }
    }

    @Test
    void whatCannotBeExportedFailsWithItsOwnCode() {
        assertFails(Format.CSV, "plain text", "export_needs_table");
        assertFails(Format.XLSX, "[{\"a\":{\"nested\":1}}]", "export_needs_table");
        assertFails(Format.PDF, " ", "export_empty");
        assertFails(Format.PDF, "a\n".repeat(20_000), "export_too_large");
        assertFails(Format.XLSX, "[{\"a\":\"" + "x".repeat(32_768) + "\"}]", "export_too_large");
        String wide = IntStream.range(0, 21).mapToObj(i -> "\"c" + i + "\":1").collect(Collectors.joining(","));
        assertFails(Format.DOCX, "[{" + wide + "}]", "export_too_large");
    }

    @Test
    void aNumberThatIsShortAsTextButHugeInPlainDigitsIsRefusedByEveryFormat() {
        String many = "[" + "{\"a\":1e899},".repeat(3_000) + "{\"a\":1}]";
        for (Format format : List.of(Format.CSV, Format.DOCX, Format.PDF, Format.XLSX)) {
            assertFails(format, "[{\"a\":1e999999999}]", "export_too_large");
            assertFails(format, "{\"rows\":[{\"a\":1e-999999999}]}", "export_too_large");
            assertFails(format, many, "export_too_large");
        }
    }

    @Test
    void aTextOfMoreParagraphsThanADocumentHoldsIsRefused() {
        assertFails(Format.DOCX, "a\n".repeat(20_000), "export_too_large");
    }

    @Test
    void aStoreThatRefusesTheFileFailsTheStep() {
        doThrow(new MediaStoreUnavailableException("down", null)).when(media)
                .putStepOutput(any(), anyInt(), anyInt(), anyString(), anyString(), any());

        assertFails(Format.CSV, TABLE, "store_unavailable");
    }

    @Test
    void theFileIsRecordedAsAStoredOutput() {
        StepContext context = context(TABLE, null);

        new ExportStepExecutor(Format.CSV, media).execute(context);

        assertThat(context.storedOutputs()).extracting(MediaOutput::name).isEqualTo(List.of("export.csv"));
        assertThat(new ExportStepExecutor(Format.CSV, media).registersStoredOutputs()).isTrue();
    }

    @Test
    void aFileNameIsMadePlain() {
        assertThat(ExportStepExecutor.fileName("Đơn hàng/../2026")).isEqualTo("Don-hang-2026");
        assertThat(ExportStepExecutor.fileName("🎉")).isEqualTo("export");
        assertThat(ExportStepExecutor.fileName(null)).isEqualTo("export");
    }
}
