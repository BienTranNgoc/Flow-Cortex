package com.flowcortex.workflow.application.document;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Reads the cells of an untrusted XLSX file as text, one row at a time, within one {@link Budget} of time and size.
 * The zip is inflated once against {@link #MAX_EXPANDED_BYTES}, and only the parts the cells need are parsed, as a
 * stream: POI's own package reader would also build trees of parts that are never used here. Formulas read as their
 * saved values, dates as ISO text and numbers as plain digits.
 */
public final class XlsxReader {

    static final int MAX_EXPANDED_BYTES = 30 * 1024 * 1024;
    /** The styles are the one part POI holds as a tree, many times the size of its text. */
    static final int MAX_STYLES_BYTES = 2 * 1024 * 1024;
    static final int MAX_ENTRIES = 1_000;
    static final int MAX_ROWS = 5_000;
    static final int MAX_COLUMNS = 100;
    static final int MAX_CHARACTERS = 150_000;
    /** As long as a PDF or DOCX may take. */
    static final Duration DEADLINE = Duration.ofSeconds(20);

    private static final String OFFICE_RELATIONS =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** One worksheet: its rows of cells, trailing empty cells left out, empty rows skipped. */
    public record Sheet(String name, List<List<String>> rows) {
    }

    /** The sheets in workbook order; {@code truncated} when a row, column or character limit left something out. */
    public record Result(List<Sheet> sheets, boolean truncated) {
    }

    /** A link from one part to another; {@code type} is the last word of its type address. */
    private record Relation(String type, String part) {
    }

    private record SheetEntry(String name, String relationId) {
    }

    private final Budget budget;
    private final Map<String, byte[]> parts;

    private XlsxReader(byte[] bytes, Budget budget) throws IOException {
        this.budget = budget;
        this.parts = inflate(bytes, budget);
    }

    /** @throws IOException when the bytes are not a readable XLSX file, expand past the limits or take too long */
    public static Result read(byte[] bytes) throws IOException {
        return read(bytes, System::nanoTime);
    }

    static Result read(byte[] bytes, LongSupplier nanoTime) throws IOException {
        try {
            return new XlsxReader(bytes, new Budget(nanoTime)).sheets();
        } catch (TooComplex e) {
            throw new IOException(e.getMessage(), e);
        } catch (SAXException | ParserConfigurationException | RuntimeException e) {
            throw new IOException("The workbook could not be read", e);
        }
    }

    /** Every entry by its name in lower case, as part names ignore case. The JDK's reader refuses some valid files. */
    private static Map<String, byte[]> inflate(byte[] bytes, Budget budget) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        int room = MAX_EXPANDED_BYTES;
        int entries = 0;
        try (ZipArchiveInputStream zip = new ZipArchiveInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipArchiveEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                budget.requireTime();
                if (++entries > MAX_ENTRIES) {
                    throw new TooComplex("too many zip entries");
                }
                byte[] part = zip.readNBytes(room + 1);
                if (part.length > room) {
                    throw new TooComplex("expanded data passed the cap");
                }
                room -= part.length;
                parts.put(partName(entry.getName()), part);
            }
        }
        if (parts.isEmpty()) {
            throw new IOException("not a zip");
        }
        return parts;
    }

    private static String partName(String path) {
        String name = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        return name.startsWith("/") ? name.substring(1) : name;
    }

    private Result sheets() throws IOException, SAXException, ParserConfigurationException {
        String workbookPart = only("officeDocument", relations(""));
        if (workbookPart == null) {
            throw new IOException("no workbook");
        }
        WorkbookHandler workbook = new WorkbookHandler();
        parse(workbookPart, workbook);
        Map<String, Relation> relations = relations(workbookPart);

        ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(InputStream.nullInputStream());
        String stringsPart = only("sharedStrings", relations);
        if (stringsPart != null) {
            parse(stringsPart, strings);
        }
        StylesTable styles = styles(only("styles", relations));
        PlainFormatter formatter = new PlainFormatter(workbook.date1904);

        List<Sheet> sheets = new ArrayList<>();
        for (SheetEntry entry : workbook.sheets) {
            Relation relation = relations.get(entry.relationId());
            if (relation == null || !"worksheet".equals(relation.type())) {
                continue; // a chart sheet has no cells
            }
            Rows rows = new Rows(budget);
            try {
                budget.spend(entry.name().length());
                parse(relation.part(), new XSSFSheetXMLHandler(styles, null, strings, rows, formatter, false));
            } catch (BudgetSpent e) {
                budget.spent = true;
            }
            sheets.add(new Sheet(entry.name(), rows.rows));
            if (budget.spent) {
                break;
            }
        }
        return new Result(sheets, budget.spent || budget.cutColumns);
    }

    private static String only(String type, Map<String, Relation> relations) {
        return relations.values().stream().filter(relation -> type.equals(relation.type())).map(Relation::part)
                .findFirst().orElse(null);
    }

    /** The links of part {@code source}, or of the package itself for an empty name, by their id. */
    private Map<String, Relation> relations(String source) throws IOException, SAXException,
            ParserConfigurationException {
        int file = source.lastIndexOf('/') + 1;
        String part = source.substring(0, file) + "_rels/" + source.substring(file) + ".rels";
        Map<String, Relation> relations = new HashMap<>();
        URI base = URI.create("/" + source);
        parse(part, new DefaultHandler() {
            @Override
            public void startElement(String uri, String localName, String name, Attributes attributes) {
                if (!"Relationship".equals(localName) || "External".equals(attributes.getValue("TargetMode"))) {
                    return;
                }
                String type = attributes.getValue("Type");
                relations.put(attributes.getValue("Id"), new Relation(type.substring(type.lastIndexOf('/') + 1),
                        partName(base.resolve(attributes.getValue("Target")).getPath())));
                if (relations.size() > MAX_ENTRIES) {
                    throw new TooComplex("too many relationships");
                }
            }
        });
        return relations;
    }

    private StylesTable styles(String part) throws IOException {
        if (part == null) {
            return new StylesTable();
        }
        if (part(part).length > MAX_STYLES_BYTES) {
            throw new TooComplex("too many styles");
        }
        return new StylesTable(budget.stream(part(part)));
    }

    private byte[] part(String name) throws IOException {
        byte[] part = parts.get(name);
        if (part == null) {
            throw new IOException("a part is missing");
        }
        return part;
    }

    private void parse(String part, ContentHandler handler) throws IOException, SAXException,
            ParserConfigurationException {
        XMLReader xml = XMLHelper.newXMLReader();
        xml.setContentHandler(handler);
        xml.parse(new InputSource(budget.stream(part(part))));
    }

    /**
     * What one file may use, over all of its parts. Every parser reads through {@link #stream}, so the clock and the
     * size are checked as it goes, also when the file names one part many times.
     */
    private static final class Budget {
        private final LongSupplier nanoTime;
        private final long deadline;
        private long bytes;
        private int rows;
        private int characters;
        private boolean cutColumns;
        private boolean spent;

        Budget(LongSupplier nanoTime) {
            this.nanoTime = nanoTime;
            this.deadline = nanoTime.getAsLong() + DEADLINE.toNanos();
        }

        void requireTime() {
            if (nanoTime.getAsLong() - deadline > 0) {
                throw new TooComplex("reading took too long");
            }
        }

        /** Counts text that is kept. */
        void spend(int length) {
            characters += length;
            if (characters > MAX_CHARACTERS) {
                throw new BudgetSpent();
            }
        }

        private void count(int read) {
            requireTime();
            bytes += Math.max(read, 0);
            if (bytes > MAX_EXPANDED_BYTES) {
                throw new TooComplex("parsed data passed the cap");
            }
        }

        InputStream stream(byte[] part) {
            return new FilterInputStream(new ByteArrayInputStream(part)) {
                @Override
                public int read() throws IOException {
                    int one = super.read();
                    count(one < 0 ? 0 : 1);
                    return one;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    int read = super.read(buffer, offset, length);
                    count(read);
                    return read;
                }
            };
        }
    }

    /** Ends the reading: the file passes a limit that leaves nothing useful to keep. */
    private static final class TooComplex extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooComplex(String message) {
            super(message, null, false, false);
        }
    }

    /** Stops the parser once the budget is spent; what was read so far is kept. */
    private static final class BudgetSpent extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BudgetSpent() {
            super("limit reached", null, false, false);
        }
    }

    private static final class WorkbookHandler extends DefaultHandler {
        private final List<SheetEntry> sheets = new ArrayList<>();
        private boolean date1904;

        @Override
        public void startElement(String uri, String localName, String name, Attributes attributes) {
            if ("workbookPr".equals(localName)) {
                String value = attributes.getValue("date1904");
                date1904 = "1".equals(value) || "true".equals(value);
            } else if ("sheet".equals(localName) && attributes.getValue("name") != null) {
                sheets.add(new SheetEntry(attributes.getValue("name"), attributes.getValue(OFFICE_RELATIONS, "id")));
                if (sheets.size() > MAX_ENTRIES) {
                    throw new TooComplex("too many sheets");
                }
            }
        }
    }

    private static final class Rows implements SheetContentsHandler {
        private final Budget budget;
        private final List<List<String>> rows = new ArrayList<>();
        private List<String> current = new ArrayList<>();

        Rows(Budget budget) {
            this.budget = budget;
        }

        @Override
        public void startRow(int rowNumber) {
            current = new ArrayList<>();
        }

        @Override
        public void endRow(int rowNumber) {
            if (current.stream().allMatch(String::isBlank)) {
                return;
            }
            if (++budget.rows > MAX_ROWS) {
                throw new BudgetSpent();
            }
            rows.add(current);
        }

        @Override
        public void cell(String reference, String value, XSSFComment comment) {
            // A few bytes can name a shared text of megabytes, so the time is checked per cell and not only per read.
            budget.requireTime();
            int column = reference == null ? current.size() : new CellReference(reference).getCol();
            if (value == null || value.isEmpty() || column < 0) {
                return;
            }
            if (column >= MAX_COLUMNS) {
                budget.cutColumns = true;
                return;
            }
            budget.spend(value.length());
            while (current.size() < column) {
                current.add("");
            }
            current.add(value);
        }
    }

    /** Keeps the stored value: a number format such as {@code #,##0} would make a later calculation misread it. */
    private static final class PlainFormatter extends DataFormatter {

        /** The longest format Excel saves; a longer one is not searched for date letters on every cell. */
        private static final int MAX_FORMAT = 255;

        private final boolean date1904;

        /** @param date1904 whether the workbook counts its days from 1904, as old Excel for Mac did, not from 1900 */
        PlainFormatter(boolean date1904) {
            this.date1904 = date1904;
        }

        @Override
        public String formatRawCellContents(double value, int formatIndex, String formatString) {
            if (formatString.length() <= MAX_FORMAT && DateUtil.isADateFormat(formatIndex, formatString)
                    && DateUtil.isValidExcelDate(value)) {
                LocalDateTime date = DateUtil.getLocalDateTime(value, date1904);
                return date.toLocalTime().equals(LocalTime.MIDNIGHT) ? date.toLocalDate().toString()
                        : date.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
            BigDecimal plain = BigDecimal.valueOf(value).stripTrailingZeros();
            return plain.scale() < 0 ? plain.setScale(0).toPlainString() : plain.toPlainString();
        }

        @Override
        public String formatRawCellContents(double value, int formatIndex, String formatString,
                boolean use1904Windowing) {
            return formatRawCellContents(value, formatIndex, formatString);
        }
    }
}
