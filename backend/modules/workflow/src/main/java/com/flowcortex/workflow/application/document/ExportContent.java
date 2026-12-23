package com.flowcortex.workflow.application.document;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What a DOCX or PDF export draws: an optional title, then either the blocks of a text or one table. */
public record ExportContent(String title, List<Block> blocks, TableData table) {

    /** {@code level} is 1 to 3 for a heading and 0 otherwise. */
    public record Block(int level, boolean bullet, String text) {
    }

    /** The content cannot be exported within the limits of its format. */
    public static final class TooLargeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooLargeException(String message) {
            super(message);
        }
    }

    static final int MAX_TABLE_ROWS = 2_000;
    static final int MAX_TABLE_COLUMNS = 20;
    /** More than the 200 pages of a PDF hold; a DOCX has no page count to stop at, and each paragraph costs memory. */
    static final int MAX_PARAGRAPHS = 10_000;

    private static final Pattern LINE_BREAK = Pattern.compile("\\R");
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+)$");
    private static final Pattern BULLET = Pattern.compile("^\\s*[-*•]\\s+(.+)$");
    private static final Pattern BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");

    public ExportContent {
        title = title == null ? null : printable(title);
        blocks = List.copyOf(blocks);
    }

    /** @throws TooLargeException when the table is over 2,000 rows or 20 columns, which a page cannot show */
    public static ExportContent ofTable(String title, TableData table) {
        if (table.rows().size() > MAX_TABLE_ROWS || table.columns().size() > MAX_TABLE_COLUMNS) {
            throw new TooLargeException("A document table holds at most " + MAX_TABLE_ROWS + " rows and "
                    + MAX_TABLE_COLUMNS + " columns.");
        }
        return new ExportContent(title, List.of(), table);
    }

    /**
     * One block per non-blank line; Markdown headings and bullets keep their role and bold marks are dropped.
     * @throws TooLargeException when there are more than {@link #MAX_PARAGRAPHS} of them
     */
    public static ExportContent ofText(String title, String text) {
        List<Block> blocks = new ArrayList<>();
        // Line by line, so a text of nothing but line breaks is never held as a list of its lines.
        for (Iterator<String> lines = LINE_BREAK.splitAsStream(text).iterator(); lines.hasNext();) {
            String line = BOLD.matcher(printable(lines.next())).replaceAll("$1").stripTrailing();
            if (line.isBlank()) {
                continue;
            }
            if (blocks.size() == MAX_PARAGRAPHS) {
                throw new TooLargeException("A document holds at most " + MAX_PARAGRAPHS + " paragraphs.");
            }
            Matcher heading = HEADING.matcher(line);
            Matcher bullet = BULLET.matcher(line);
            if (heading.matches()) {
                blocks.add(new Block(Math.min(heading.group(1).length(), 3), false, heading.group(2)));
            } else if (bullet.matches()) {
                blocks.add(new Block(0, true, bullet.group(1)));
            } else {
                blocks.add(new Block(0, false, line));
            }
        }
        return new ExportContent(title, blocks, null);
    }

    /** Without the control characters that neither XML nor a PDF font can carry; a tab or line break is a space. */
    static String printable(String text) {
        return text.replaceAll("[\\t\\r\\n]+", " ").replaceAll("\\p{Cntrl}", "");
    }
}
