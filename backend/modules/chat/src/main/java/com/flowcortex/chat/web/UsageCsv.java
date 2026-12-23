package com.flowcortex.chat.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

/**
 * RFC 4180 rows with a byte-order mark, so Excel reads them as UTF-8. A missing value is an empty cell, and text
 * that a spreadsheet would run as a formula gets a leading apostrophe.
 */
final class UsageCsv {

    private static final String BOM = "\uFEFF";
    private static final String FORMULA_TRIGGERS = "=+-@\t\r";

    private UsageCsv() {
    }

    static String render(List<String> header, List<List<Object>> rows) {
        StringBuilder out = new StringBuilder(BOM).append(line(header));
        rows.forEach(row -> out.append(line(row)));
        return out.toString();
    }

    private static String line(List<?> cells) {
        return cells.stream().map(UsageCsv::cell).collect(Collectors.joining(",", "", "\r\n"));
    }

    private static String cell(Object value) {
        String text = switch (value) {
            case null -> "";
            case BigDecimal number -> number.toPlainString();
            default -> value.toString();
        };
        if (!text.isEmpty() && !(value instanceof Number) && FORMULA_TRIGGERS.indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
