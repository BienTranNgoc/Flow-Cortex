package com.flowcortex.workflow.application.document;

import com.fasterxml.jackson.databind.JsonNode;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/**
 * Writes {@link ExportContent} as an A4 PDF with an embedded font that covers Vietnamese. A character the font lacks
 * is drawn as {@code ?}.
 */
public final class PdfFile {

    static final int MAX_PAGES = 200;

    private static final String REGULAR = "/fonts/be-vietnam-pro-400.ttf";
    private static final String BOLD = "/fonts/be-vietnam-pro-700.ttf";
    private static final float MARGIN = 50;
    private static final float BODY_SIZE = 11;
    private static final float TITLE_SIZE = 20;
    private static final float[] HEADING_SIZES = {16, 14, 12};
    private static final float CELL_SIZE = 9;
    private static final float CELL_PADDING = 4;
    private static final float LINE_HEIGHT = 1.4f;
    private static final float BULLET_INDENT = 14;
    private static final int LANDSCAPE_FROM_COLUMNS = 6;

    private PdfFile() {
    }

    /** @throws ExportContent.TooLargeException when the content needs more than {@link #MAX_PAGES} pages */
    public static byte[] write(ExportContent content) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            boolean landscape = content.table() != null && content.table().columns().size() >= LANDSCAPE_FROM_COLUMNS;
            try (Pages pages = new Pages(document, landscape)) {
                if (content.title() != null) {
                    pages.paragraph(content.title(), pages.bold, TITLE_SIZE, 0, 10);
                }
                for (ExportContent.Block block : content.blocks()) {
                    if (block.level() > 0) {
                        pages.paragraph(block.text(), pages.bold, HEADING_SIZES[block.level() - 1], 0, 6);
                    } else if (block.bullet()) {
                        pages.paragraph("• " + block.text(), pages.regular, BODY_SIZE, BULLET_INDENT, 4);
                    } else {
                        pages.paragraph(block.text(), pages.regular, BODY_SIZE, 0, 6);
                    }
                }
                if (content.table() != null) {
                    pages.table(content.table());
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    private static final class Pages implements AutoCloseable {
        private final PDDocument document;
        private final PDRectangle size;
        private final PDFont regular;
        private final PDFont bold;
        private final Map<PDFont, Map<Integer, Float>> widths = new HashMap<>();
        private PDPageContentStream stream;
        private float y;

        Pages(PDDocument document, boolean landscape) throws IOException {
            this.document = document;
            this.size = landscape ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth())
                    : PDRectangle.A4;
            this.regular = load(document, REGULAR);
            this.bold = load(document, BOLD);
            newPage();
        }

        private static PDFont load(PDDocument document, String resource) throws IOException {
            try (InputStream font = PdfFile.class.getResourceAsStream(resource)) {
                if (font == null) {
                    throw new IOException("Missing font " + resource);
                }
                return PDType0Font.load(document, font, true);
            }
        }

        private void newPage() throws IOException {
            if (document.getNumberOfPages() >= MAX_PAGES) {
                throw new ExportContent.TooLargeException("A PDF export holds at most " + MAX_PAGES + " pages.");
            }
            close();
            PDPage page = new PDPage(size);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            y = size.getHeight() - MARGIN;
        }

        void paragraph(String text, PDFont font, float fontSize, float indent, float after) throws IOException {
            float lineHeight = fontSize * LINE_HEIGHT;
            for (String line : wrap(text, font, fontSize, size.getWidth() - 2 * MARGIN - indent)) {
                if (y - lineHeight < MARGIN) {
                    newPage();
                }
                y -= lineHeight;
                draw(line, font, fontSize, MARGIN + indent, y);
            }
            y -= after;
        }

        void table(TableData table) throws IOException {
            float cellWidth = (size.getWidth() - 2 * MARGIN) / table.columns().size();
            List<List<String>> header = cells(table.columns(), bold, cellWidth);
            row(header, bold, cellWidth, header);
            for (List<JsonNode> values : table.rows()) {
                row(cells(values.stream().map(TableData::display).toList(), regular, cellWidth), regular, cellWidth,
                        header);
            }
        }

        private List<List<String>> cells(List<String> texts, PDFont font, float cellWidth) throws IOException {
            List<List<String>> cells = new ArrayList<>();
            for (String text : texts) {
                cells.add(wrap(ExportContent.printable(text), font, CELL_SIZE, cellWidth - 2 * CELL_PADDING));
            }
            return cells;
        }

        /** Draws one row, its lines continuing on the next page under a repeated header when they do not fit. */
        private void row(List<List<String>> cells, PDFont font, float cellWidth, List<List<String>> header)
                throws IOException {
            float lineHeight = CELL_SIZE * LINE_HEIGHT;
            int lines = Math.max(1, cells.stream().mapToInt(List::size).max().orElse(1));
            int drawn = 0;
            while (drawn < lines) {
                int fitting = (int) ((y - MARGIN - 2 * CELL_PADDING) / lineHeight);
                float fullPage = size.getHeight() - 2 * MARGIN - 2 * CELL_PADDING;
                boolean splits = lines * lineHeight > fullPage / 2;
                if (fitting < 1 || !splits && fitting < lines) {
                    newPage();
                    if (cells != header) {
                        row(header.stream().map(cell -> cell.subList(0, Math.min(cell.size(), 3))).toList(), bold,
                                cellWidth, cells);
                    }
                    fitting = (int) ((y - MARGIN - 2 * CELL_PADDING) / lineHeight);
                }
                int part = Math.min(fitting, lines - drawn);
                float height = part * lineHeight + 2 * CELL_PADDING;
                stream.setStrokingColor(Color.LIGHT_GRAY);
                for (int column = 0; column < cells.size(); column++) {
                    float x = MARGIN + column * cellWidth;
                    stream.addRect(x, y - height, cellWidth, height);
                    stream.stroke();
                    List<String> cell = cells.get(column);
                    for (int line = drawn; line < Math.min(drawn + part, cell.size()); line++) {
                        draw(cell.get(line), font, CELL_SIZE, x + CELL_PADDING,
                                y - CELL_PADDING - (line - drawn + 1) * lineHeight + 3);
                    }
                }
                y -= height;
                drawn += part;
            }
        }

        private void draw(String line, PDFont font, float fontSize, float x, float baseline) throws IOException {
            if (line.isEmpty()) {
                return;
            }
            stream.beginText();
            stream.setFont(font, fontSize);
            stream.newLineAtOffset(x, baseline);
            stream.showText(line);
            stream.endText();
        }

        /** Breaks at spaces, and inside a word only when the word alone is wider than the line. */
        private List<String> wrap(String text, PDFont font, float fontSize, float room) throws IOException {
            List<String> lines = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            float lineWidth = 0;
            int lastSpace = -1;
            int[] points = Normalizer.normalize(text, Normalizer.Form.NFC).codePoints().toArray();
            for (int point : points) {
                int shown = width(point, font) == null ? '?' : point;
                line.appendCodePoint(shown);
                lineWidth += advance(shown, font, fontSize);
                if (shown == ' ') {
                    lastSpace = line.length() - 1;
                }
                if (lineWidth > room && line.length() > Character.charCount(shown)) {
                    int cut = lastSpace > 0 ? lastSpace : line.length() - Character.charCount(shown);
                    lines.add(line.substring(0, cut).stripTrailing());
                    String rest = line.substring(cut).stripLeading();
                    line.setLength(0);
                    line.append(rest);
                    lineWidth = 0;
                    for (int kept : rest.codePoints().toArray()) {
                        lineWidth += advance(kept, font, fontSize);
                    }
                    lastSpace = -1;
                }
            }
            lines.add(line.toString().stripTrailing());
            return lines;
        }

        private float advance(int point, PDFont font, float fontSize) throws IOException {
            Float width = width(point, font);
            return width == null ? 0 : width / 1000 * fontSize;
        }

        /** The advance of a character in thousandths of the font size, or null when the font has no glyph for it. */
        private Float width(int point, PDFont font) throws IOException {
            Map<Integer, Float> known = widths.computeIfAbsent(font, any -> new HashMap<>());
            if (!known.containsKey(point)) {
                Float width;
                try {
                    width = font.getStringWidth(Character.toString(point));
                } catch (IllegalArgumentException e) {
                    width = null;
                }
                known.put(point, width);
            }
            return known.get(point);
        }

        @Override
        public void close() throws IOException {
            if (stream != null) {
                stream.close();
                stream = null;
            }
        }
    }
}
