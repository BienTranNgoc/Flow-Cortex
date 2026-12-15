package com.flowcortex.cvcheck.application;

import java.io.IOException;
import java.io.Writer;
import java.time.Duration;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Reads the text of an untrusted PDF within fixed bounds: a 64 MB memory budget for the parsed file, the page count
 * checked before any text is read, a 20 second deadline checked between pages and every 1,000 operators inside one,
 * and a cap on the text and on the glyphs of one page. A file that breaks a bound or cannot be read is an
 * {@link IOException}; a file with more pages than {@link CvValidityGate#MAX_PAGES} comes back with no text.
 */
public final class PdfTextExtractor {

    static final long MEMORY_BYTES = 64L * 1024 * 1024;
    static final Duration DEADLINE = Duration.ofSeconds(20);
    static final int MAX_TEXT_CHARS = 100_000;
    static final int MAX_PAGE_GLYPHS = 2 * MAX_TEXT_CHARS;
    static final int OPERATORS_PER_CLOCK_READ = 1_000;

    public record ExtractedPdf(String text, int pageCount) {
    }

    private PdfTextExtractor() {
    }

    public static String extract(byte[] pdfBytes) throws IOException {
        return extractWithMeta(pdfBytes).text();
    }

    public static ExtractedPdf extractWithMeta(byte[] pdfBytes) throws IOException {
        return extractWithMeta(pdfBytes, DEADLINE);
    }

    static ExtractedPdf extractWithMeta(byte[] pdfBytes, Duration deadline) throws IOException {
        if (pdfBytes == null || pdfBytes.length == 0) {
            return new ExtractedPdf("", 0);
        }
        long stopAt = System.nanoTime() + deadline.toNanos();
        try (PDDocument document = Loader.loadPDF(pdfBytes, "", null, null,
                MemoryUsageSetting.setupMainMemoryOnly(MEMORY_BYTES).streamCache)) {
            int pageCount = document.getNumberOfPages();
            if (pageCount > CvValidityGate.MAX_PAGES) {
                return new ExtractedPdf("", pageCount);
            }
            if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent()) {
                throw new IOException("the PDF does not allow text extraction");
            }
            CappedWriter out = new CappedWriter();
            try {
                new BoundedStripper(stopAt).writeText(document, out);
            } catch (CapReached ex) {
                // the writer already holds the text up to the cap
            }
            return new ExtractedPdf(out.text().strip(), pageCount);
        } catch (RuntimeException ex) {
            throw new IOException("the PDF could not be read", ex);
        }
    }

    private static final class CapReached extends IOException {
        private static final long serialVersionUID = 1L;

        CapReached() {
            super("text cap reached");
        }
    }

    private static final class PageGlyphLimit extends RuntimeException {
        private static final long serialVersionUID = 1L;

        PageGlyphLimit() {
            super("page glyph limit reached", null, false, false);
        }
    }

    private static final class CappedWriter extends Writer {
        private final StringBuilder text = new StringBuilder();

        @Override
        public void write(char[] buffer, int offset, int length) throws IOException {
            int room = MAX_TEXT_CHARS - text.length();
            if (length <= room) {
                text.append(buffer, offset, length);
                return;
            }
            text.append(buffer, offset, room);
            throw new CapReached();
        }

        String text() {
            return text.toString();
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private static final class BoundedStripper extends PDFTextStripper {

        private final long stopAt;
        private IOException stop;
        private int operators;
        private int glyphs;

        BoundedStripper(long stopAt) throws IOException {
            this.stopAt = stopAt;
            setEndPage(CvValidityGate.MAX_PAGES);
            setLineSeparator("\n");
            setPageEnd("\n");
        }

        private boolean pastDeadline() {
            return System.nanoTime() - stopAt > 0;
        }

        @Override
        public void processPage(PDPage page) throws IOException {
            stop = null;
            operators = 0;
            glyphs = 0;
            try {
                super.processPage(page);
            } catch (PageGlyphLimit ex) {
                throw new IOException("a page holds too many glyphs", ex);
            }
            if (stop != null) {
                // an operator PDFBox swallows (a form XObject) hid the stop from the page loop
                throw stop;
            }
        }

        @Override
        protected void startPage(PDPage page) throws IOException {
            if (pastDeadline()) {
                throw new IOException("extraction deadline reached");
            }
            super.startPage(page);
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if (stop != null) {
                throw stop;
            }
            if (++operators % OPERATORS_PER_CLOCK_READ == 0 && pastDeadline()) {
                stop = new IOException("extraction deadline reached");
                throw stop;
            }
            super.processOperator(operator, operands);
        }

        @Override
        protected void processTextPosition(TextPosition text) {
            if (++glyphs > MAX_PAGE_GLYPHS) {
                throw new PageGlyphLimit();
            }
            super.processTextPosition(text);
        }
    }
}
