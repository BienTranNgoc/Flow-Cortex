package com.flowcortex.workflow.application.document;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/**
 * Writes a table as CSV or XLSX. A text cell a spreadsheet would run as a formula is neutralised: a leading
 * apostrophe in CSV, the quote-prefix style on a text cell in XLSX. Number cells stay numbers.
 */
public final class TableFiles {

    private static final String BYTE_ORDER_MARK = "\uFEFF";
    private static final int ROWS_IN_MEMORY = 100;

    private TableFiles() {
    }

    /** UTF-8 with a byte order mark, which Excel needs to read Vietnamese, and CRLF line ends. */
    public static byte[] csv(TableData table) {
        StringBuilder out = new StringBuilder(BYTE_ORDER_MARK);
        out.append(table.columns().stream().map(TableFiles::csvText).collect(Collectors.joining(","))).append("\r\n");
        for (List<JsonNode> row : table.rows()) {
            List<String> cells = new ArrayList<>();
            for (JsonNode value : row) {
                cells.add(value.isNumber() ? TableData.display(value) : csvText(TableData.display(value)));
            }
            out.append(String.join(",", cells)).append("\r\n");
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csvText(String text) {
        String safe = runsAsFormula(text) ? "'" + text : text;
        boolean quoted = safe.chars().anyMatch(c -> c == ',' || c == '"' || c == '\n' || c == '\r' || c == ';')
                || !safe.equals(safe.strip());
        return quoted ? "\"" + safe.replace("\"", "\"\"") + "\"" : safe;
    }

    /** A spreadsheet skips leading blanks, and a tab or carriage return, before it looks for the formula sign. */
    static boolean runsAsFormula(String text) {
        String shown = text.strip();
        return !shown.isEmpty() && "=+-@＝＋－＠".indexOf(shown.charAt(0)) >= 0
                || !text.isEmpty() && (text.charAt(0) == '\t' || text.charAt(0) == '\r');
    }

    /** @throws ExportContent.TooLargeException when a cell is longer than a spreadsheet cell can be */
    public static byte[] xlsx(TableData table, String sheetName) throws IOException {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(ROWS_IN_MEMORY);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(WorkbookUtil.createSafeSheetName(sheetName == null ? "Sheet1"
                    : sheetName));
            CellStyle plain = workbook.createCellStyle();
            CellStyle quoted = workbook.createCellStyle();
            quoted.setQuotePrefixed(true);
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle header = workbook.createCellStyle();
            header.setFont(bold);
            header.setQuotePrefixed(true);
            Row first = sheet.createRow(0);
            for (int i = 0; i < table.columns().size(); i++) {
                writeText(first.createCell(i), table.columns().get(i), header);
            }
            sheet.createFreezePane(0, 1);
            int rowNumber = 1;
            for (List<JsonNode> values : table.rows()) {
                Row row = sheet.createRow(rowNumber++);
                for (int i = 0; i < values.size(); i++) {
                    JsonNode value = values.get(i);
                    if (value.isNumber()) {
                        row.createCell(i).setCellValue(value.doubleValue());
                    } else if (value.isBoolean()) {
                        row.createCell(i).setCellValue(value.booleanValue());
                    } else if (!value.isNull()) {
                        writeText(row.createCell(i), value.asText(), runsAsFormula(value.asText()) ? quoted : plain);
                    }
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static void writeText(Cell cell, String text, CellStyle style) {
        if (text.length() > SpreadsheetVersion.EXCEL2007.getMaxTextLength()) {
            throw new ExportContent.TooLargeException("A spreadsheet cell holds at most "
                    + SpreadsheetVersion.EXCEL2007.getMaxTextLength() + " characters.");
        }
        cell.setCellValue(text);
        cell.setCellStyle(style);
    }
}
