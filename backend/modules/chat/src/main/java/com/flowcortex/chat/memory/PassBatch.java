package com.flowcortex.chat.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What one learning pass reads: the rows after the cursor, oldest first, up to the first streaming row. Every
 * row walked is examined; only live member text and finished, non-blank assistant text is sent. The walk ends at 40
 * sent messages or 16 000 sent characters ({@code cut}); a single message longer than what is left is cut to
 * fit, not dropped. {@code throughSeq} is the last row examined (the cursor when none was). Pure.
 */
record PassBatch(List<Sent> sent, int throughSeq, boolean cut) {

    static final int MAX_MESSAGES = 40;
    static final int MAX_CHARS = 16_000;

    /** A {@code chat_message} row as the pass needs it; {@code superseded} when an edit replaced it. */
    record Row(int seq, String role, String kind, String status, String body, boolean superseded) {

        Row(int seq, String role, String kind, String status, String body) {
            this(seq, role, kind, status, body, false);
        }
    }

    /** A message sent to the model: its text has no delimiters and fits the budget. */
    record Sent(int seq, String role, String text) {
    }

    static PassBatch from(List<Row> rows, int cursor) {
        List<Row> later = rows.stream().filter(row -> row.seq() > cursor)
                .sorted(Comparator.comparingInt(Row::seq)).toList();
        List<Sent> sent = new ArrayList<>();
        int through = cursor;
        int chars = 0;
        boolean cut = false;
        for (Row row : later) {
            if ("streaming".equals(row.status())) {
                break;
            }
            String text = sendable(row) ? FactText.stripDelimiters(row.body()).strip() : "";
            if (text.isEmpty()) {
                through = row.seq();
                continue;
            }
            int room = MAX_CHARS - chars;
            if (sent.size() >= MAX_MESSAGES || room <= 0) {
                cut = true;
                break;
            }
            int length = text.codePointCount(0, text.length());
            if (length > room) {
                text = text.substring(0, text.offsetByCodePoints(0, room));
                length = room;
            }
            sent.add(new Sent(row.seq(), row.role(), text));
            chars += length;
            through = row.seq();
        }
        return new PassBatch(List.copyOf(sent), through, cut);
    }

    /** Each sent message as {@code Member:} or {@code Assistant:} text inside its own {@code <<<MESSAGE>>>} block. */
    String render() {
        StringBuilder out = new StringBuilder();
        for (Sent message : sent) {
            if (!out.isEmpty()) {
                out.append('\n');
            }
            out.append("<<<MESSAGE>>>\n").append("user".equals(message.role()) ? "Member: " : "Assistant: ")
                    .append(message.text()).append("\n<<<END>>>");
        }
        return out.toString();
    }

    private static boolean sendable(Row row) {
        if (row.superseded() || !"text".equals(row.kind()) || row.body() == null) {
            return false;
        }
        if ("user".equals(row.role())) {
            return true;
        }
        return "done".equals(row.status()) || "stopped".equals(row.status());
    }
}
