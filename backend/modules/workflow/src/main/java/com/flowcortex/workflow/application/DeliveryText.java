package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.workflow.application.document.ExportContent;
import com.flowcortex.workflow.application.document.TableData;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/** The text of a delivered message: readable for a person, escaped for the channel and within its length. */
final class DeliveryText {

    private static final String MORE = "…";

    /** Text ready for the channel, and whether some of it was left out. */
    record Fitted(String text, boolean shortened) {
    }

    private DeliveryText() {
    }

    /** What a person reads in place of a step's output: its text, or its rows one per line, else the output itself. */
    static String readable(String input) {
        String text = StepText.of(input);
        if (!text.equals(input)) {
            return text;
        }
        return table(input).map(DeliveryText::lines).orElse(text);
    }

    /** Whether the input is only data about a file or another structure, with no text and no rows to read. */
    static boolean isBareObject(String input) {
        return input != null && input.stripLeading().startsWith("{") && StepText.of(input).equals(input)
                && table(input).isEmpty();
    }

    private static Optional<TableData> table(String input) {
        try {
            return TableData.parse(input);
        } catch (ExportContent.TooLargeException e) {
            return Optional.empty();
        }
    }

    private static String lines(TableData table) {
        StringBuilder lines = new StringBuilder(String.join(" | ", table.columns()));
        for (List<JsonNode> row : table.rows()) {
            lines.append('\n').append(row.stream().map(TableData::display).collect(Collectors.joining(" | ")));
        }
        return lines.toString();
    }

    /**
     * {@code raw} with every character escaped on its own, cut between characters so the escaped text is at most
     * {@code maxLength} long and no escape sequence or surrogate pair is split. A cut text ends in an ellipsis.
     */
    static Fitted fit(String raw, int maxLength, UnaryOperator<String> escape) {
        String text = raw.strip();
        StringBuilder fitted = new StringBuilder(Math.min(text.length(), maxLength));
        int lengthWithRoomForMore = 0;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            String escaped = escape.apply(Character.toString(codePoint));
            if (fitted.length() + escaped.length() > maxLength) {
                fitted.setLength(lengthWithRoomForMore);
                return new Fitted(fitted.append(MORE).toString(), true);
            }
            fitted.append(escaped);
            if (fitted.length() + MORE.length() <= maxLength) {
                lengthWithRoomForMore = fitted.length();
            }
            i += Character.charCount(codePoint);
        }
        return new Fitted(fitted.toString(), false);
    }

    /** Telegram's HTML mode reads these three characters as markup. */
    static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
