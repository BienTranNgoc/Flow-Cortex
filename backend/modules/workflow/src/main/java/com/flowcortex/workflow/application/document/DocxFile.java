package com.flowcortex.workflow.application.document;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/** Writes {@link ExportContent} as a DOCX file. */
public final class DocxFile {

    private static final String FONT = "Arial";
    private static final int BODY_SIZE = 11;
    private static final int TITLE_SIZE = 20;
    private static final int[] HEADING_SIZES = {16, 14, 12};
    private static final int BULLET_INDENT = 360;

    private DocxFile() {
    }

    public static byte[] write(ExportContent content) throws IOException {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (content.title() != null) {
                write(document.createParagraph(), content.title(), TITLE_SIZE, true);
            }
            for (ExportContent.Block block : content.blocks()) {
                XWPFParagraph paragraph = document.createParagraph();
                paragraph.setSpacingAfter(120);
                if (block.level() > 0) {
                    write(paragraph, block.text(), HEADING_SIZES[block.level() - 1], true);
                } else if (block.bullet()) {
                    paragraph.setIndentationLeft(BULLET_INDENT);
                    write(paragraph, "• " + block.text(), BODY_SIZE, false);
                } else {
                    write(paragraph, block.text(), BODY_SIZE, false);
                }
            }
            if (content.table() != null) {
                table(document, content.table());
            }
            document.write(out);
            return out.toByteArray();
        }
    }

    private static void table(XWPFDocument document, TableData data) {
        int width = data.columns().size();
        XWPFTable table = document.createTable(1, width);
        table.setWidth("100%");
        XWPFTableRow header = table.getRow(0);
        header.setRepeatHeader(true);
        for (int i = 0; i < width; i++) {
            write(header.getCell(i).getParagraphs().getFirst(), data.columns().get(i), BODY_SIZE, true);
        }
        for (List<JsonNode> values : data.rows()) {
            XWPFTableRow row = table.createRow();
            for (int i = 0; i < width; i++) {
                write(row.getCell(i).getParagraphs().getFirst(), TableData.display(values.get(i)), BODY_SIZE, false);
            }
        }
    }

    private static void write(XWPFParagraph paragraph, String text, int size, boolean bold) {
        XWPFRun run = paragraph.createRun();
        run.setFontFamily(FONT);
        run.setFontSize(size);
        run.setBold(bold);
        run.setText(ExportContent.printable(text));
    }
}
