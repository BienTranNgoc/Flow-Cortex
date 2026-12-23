package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.connector.api.DocumentTexts;
import com.flowcortex.connector.api.DriveFileText;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.RunInput;
import com.flowcortex.workflow.application.provider.DubProperties;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** The {@code document.read} step; the PDF and DOCX extraction itself is tested with {@code DocumentText}. */
class DocumentReadStepExecutorTest {

    private static final String PDF = "application/pdf";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String STORED =
            "{\"key\":\"media\",\"bucket\":\"flowcortex-media\",\"objectKey\":\"runs/r/inputs/media\"}";
    private static final UUID RUN = UUID.randomUUID();

    private final MediaJobs media = mock(MediaJobs.class);
    private final DocumentTexts texts = mock(DocumentTexts.class);
    @SuppressWarnings("unchecked")
    private final DocumentReadStepExecutor executor = new DocumentReadStepExecutor(media, texts,
            mock(DubProperties.class), mock(ObjectProvider.class));

    private JsonNode read(String mime, byte[] bytes, String config) throws IOException {
        when(media.runInputs(RUN)).thenReturn(List.of(new RunInput("media", "document", mime, "https://x",
                Instant.EPOCH)));
        when(media.openDownloadable("flowcortex-media", "runs/r/inputs/media"))
                .thenReturn(new ByteArrayInputStream(bytes));
        return new ObjectMapper().readTree(executor.execute(new StepContext(RUN, UUID.randomUUID(), 1,
                "document.read", (short) 1, null, config, STORED)));
    }

    private void assertFails(String mime, byte[] bytes, String config, String code) {
        assertThatThrownBy(() -> read(mime, bytes, config)).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    private static byte[] workbook() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sales = workbook.createSheet("Bán hàng");
            CellStyle money = workbook.createCellStyle();
            money.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00"));
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            Row header = sales.createRow(0);
            header.createCell(0).setCellValue("Món");
            header.createCell(1).setCellValue("Giá");
            header.createCell(3).setCellValue("Món");
            Row row = sales.createRow(2);
            row.createCell(0).setCellValue("Phở\tbò");
            row.createCell(1).setCellValue(1234567.5);
            row.getCell(1).setCellStyle(money);
            row.createCell(2).setCellValue(LocalDate.of(2026, 5, 1));
            row.getCell(2).setCellStyle(date);
            row.createCell(3).setCellValue("0901234567");
            workbook.createSheet("Trống");
            workbook.createSheet("Kho").createRow(0).createCell(0).setCellValue("Mã");
            workbook.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void aWorkbookGivesItsTextAndTheRowsOfItsFirstSheet() throws IOException {
        JsonNode output = read(XLSX, workbook(), null);

        assertThat(output.get("fileType").asText()).isEqualTo("xlsx");
        assertThat(output.get("text").asText()).isEqualTo("# Bán hàng\nMón\tGiá\t\tMón\n"
                + "Phở bò\t1234567.5\t2026-05-01\t0901234567\n\n# Kho\nMã");
        assertThat(output.get("sheet").asText()).isEqualTo("Bán hàng");
        assertThat(output.get("rows").toString()).isEqualTo("[{\"Món\":\"Phở\\tbò\",\"Giá\":1234567.5,"
                + "\"Column 3\":\"2026-05-01\",\"Món 2\":\"0901234567\"}]");
        assertThat(output.get("truncated").asBoolean()).isFalse();
    }

    @Test
    void longHeadersRepeatedOnEveryRowStayWithinTheOutputBudget() throws IOException {
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Wide");
            Row header = sheet.createRow(0);
            for (int i = 0; i < 100; i++) {
                header.createCell(i).setCellValue(i + "h".repeat(1_000));
            }
            for (int i = 1; i <= 1_000; i++) {
                sheet.createRow(i).createCell(0).setCellValue(i);
            }
            workbook.write(out);
            bytes = out.toByteArray();
        }

        JsonNode output = read(XLSX, bytes, null);

        assertThat(output.toString().length()).isLessThan(2_000_000);
        assertThat(output.get("truncated").asBoolean()).isTrue();
        assertThat(output.get("rows")).isNotEmpty();
        assertThat(output.get("rows").get(0).fieldNames().next()).hasSize(200);
    }

    @Test
    void anOldOfficeFileIsNotReportedAsPasswordProtected() throws IOException {
        assertFails(XLSX, compoundFile("WordDocument"), null, "document_old_format");
    }

    @Test
    void aWorkbookCountingFrom1904GivesTheDatesItShows() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.getCTWorkbook().getWorkbookPr().setDate1904(true);
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            Row row = workbook.createSheet("D").createRow(0);
            row.createCell(0).setCellValue(LocalDate.of(2026, 5, 1));
            row.getCell(0).setCellStyle(date);
            workbook.write(out);

            assertThat(row.getCell(0).getLocalDateTimeCellValue().toLocalDate()).isEqualTo("2026-05-01");
            assertThat(read(XLSX, out.toByteArray(), null).get("text").asText()).isEqualTo("# D\n2026-05-01");
        }
    }

    /** An OLE2 file, the container of the old Office formats and of a locked new one, holding one stream. */
    private static byte[] compoundFile(String stream) throws IOException {
        try (POIFSFileSystem file = new POIFSFileSystem(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            file.createDocument(new ByteArrayInputStream(new byte[5_000]), stream);
            file.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    @Test
    void oneSheetCanBeChosenByName() throws IOException {
        assertThat(read(XLSX, workbook(), "{\"sheet\":\"kho\"}").get("text").asText()).isEqualTo("# Kho\nMã");
        assertFails(XLSX, workbook(), "{\"sheet\":\"khác\"}", "document_sheet_not_found");
        assertFails(XLSX, workbook(), "{\"sheet\":\"Trống\"}", "document_no_text");
    }

    @Test
    void aZipThatExpandsPastTheCapAndABrokenFileAreUnreadable() throws IOException {
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bomb)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] megabyte = new byte[1024 * 1024];
            for (int i = 0; i < 31; i++) {
                zip.write(megabyte);
            }
            zip.closeEntry();
        }

        assertFails(XLSX, bomb.toByteArray(), null, "document_unreadable");
        assertFails(XLSX, new byte[] {'P', 'K', 3, 4, 0}, null, "document_unreadable");
    }

    @Test
    void aPasswordProtectedFileSaysSo() throws IOException {
        assertFails(XLSX, compoundFile("EncryptedPackage"), null, "document_encrypted");
        when(texts.fromBytes(any(), any())).thenReturn(new DriveFileText("", "pdf", false, false, "encrypted"));
        assertFails(PDF, "%PDF-".getBytes(), null, "document_encrypted");
    }

    @Test
    void aPdfGivesItsTextAndAScanHasNone() throws IOException {
        when(texts.fromBytes(any(), any())).thenReturn(new DriveFileText("Xin chào", "pdf", true, false, null));

        assertThat(read(PDF, "%PDF-".getBytes(), null).toString())
                .isEqualTo("{\"fileType\":\"pdf\",\"text\":\"Xin chào\",\"truncated\":true}");

        when(texts.fromBytes(any(), any())).thenReturn(new DriveFileText("", "pdf", false, true, null));
        assertFails(PDF, "%PDF-".getBytes(), null, "document_no_text");
    }

    @Test
    void aFileOverTheCapAndARunWithoutADocumentAreRefused() {
        assertFails(PDF, new byte[DocumentReadStepExecutor.MAX_BYTES + 1], null, "document_unreadable");
        when(media.runInputs(RUN)).thenReturn(List.of());
        assertThatThrownBy(() -> executor.execute(new StepContext(RUN, UUID.randomUUID(), 1, "document.read",
                (short) 1, null, null, STORED))).isInstanceOfSatisfying(StepFailedException.class,
                        e -> assertThat(e.code()).isEqualTo("input_rejected"));
    }
}
