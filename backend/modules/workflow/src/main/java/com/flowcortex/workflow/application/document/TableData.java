package com.flowcortex.workflow.application.document;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A table that travels between steps as a JSON array of row objects with scalar values. Each row holds one cell per
 * column, {@link NullNode} where the row lacks the key.
 */
public record TableData(List<String> columns, List<List<JsonNode>> rows) {

    public static final int MAX_ROWS = 5_000;
    public static final int MAX_COLUMNS = 100;
    /** A name repeats on every row of the JSON, so a long one is paid for thousands of times. */
    public static final int MAX_COLUMN_NAME = 200;
    /** What an export may write for all decimals of one table together. */
    static final int MAX_NUMBER_CHARACTERS = 2_000_000;

    /** Digits a double and a spreadsheet keep; a leading zero marks a code or a phone number, so it stays text. */
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9]\\d{0,14})(\\.\\d{1,10})?");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    public TableData {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }

    /**
     * The table in {@code output}: a non-empty array of scalar-valued objects, on its own or under {@code rows} or
     * {@code json}. Empty for anything else and for a table over {@link #MAX_ROWS} or {@link #MAX_COLUMNS}.
     * @throws ExportContent.TooLargeException when a number passes {@link PlainNumbers#MAX_DIGITS} in plain digits,
     *     or all of them together {@link #MAX_NUMBER_CHARACTERS}
     */
    public static Optional<TableData> parse(String output) {
        if (output == null || output.isBlank()) {
            return Optional.empty();
        }
        try {
            return from(JSON.readTree(output));
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    private static Optional<TableData> from(JsonNode root) {
        JsonNode table = root;
        for (String envelope : List.of("json", "rows")) {
            if (table != null && table.isObject() && table.has(envelope)) {
                table = table.get(envelope);
            }
        }
        if (table == null || !table.isArray() || table.isEmpty() || table.size() > MAX_ROWS) {
            return Optional.empty();
        }
        Set<String> columns = new LinkedHashSet<>();
        for (JsonNode row : table) {
            if (!row.isObject()) {
                return Optional.empty();
            }
            for (JsonNode value : row) {
                if (value.isContainerNode()) {
                    return Optional.empty();
                }
            }
            row.fieldNames().forEachRemaining(columns::add);
        }
        if (columns.isEmpty() || columns.size() > MAX_COLUMNS) {
            return Optional.empty();
        }
        requireShortNumbers(table);
        List<List<JsonNode>> rows = new ArrayList<>();
        for (JsonNode row : table) {
            List<JsonNode> cells = new ArrayList<>();
            columns.forEach(column -> cells.add(row.has(column) ? row.get(column) : NullNode.getInstance()));
            rows.add(cells);
        }
        return Optional.of(new TableData(List.copyOf(columns), rows));
    }

    /** Only a decimal can be longer written out than it was in the JSON, so only decimals are counted. */
    private static void requireShortNumbers(JsonNode table) {
        long total = 0;
        for (JsonNode row : table) {
            for (JsonNode value : row) {
                total += PlainNumbers.digits(value);
                if (PlainNumbers.holdsLong(value) || total > MAX_NUMBER_CHARACTERS) {
                    throw new ExportContent.TooLargeException("The table holds a number of more than "
                            + PlainNumbers.MAX_DIGITS + " digits, or too many long ones.");
                }
            }
        }
    }

    /**
     * The first row names the columns, a blank or repeated name getting its number and a long one cut to
     * {@link #MAX_COLUMN_NAME}; a plain number becomes one.
     */
    public static TableData fromCells(List<List<String>> cells) {
        if (cells.isEmpty()) {
            return new TableData(List.of(), List.of());
        }
        int width = cells.stream().mapToInt(List::size).max().orElse(0);
        Set<String> columns = new LinkedHashSet<>();
        for (int i = 0; i < width; i++) {
            String name = i < cells.getFirst().size() ? cut(cells.getFirst().get(i).strip()) : "";
            String base = name.isEmpty() ? "Column " + (i + 1) : name;
            String unique = base;
            for (int n = 2; !columns.add(unique); n++) {
                unique = base + " " + n;
            }
        }
        List<List<JsonNode>> rows = new ArrayList<>();
        for (List<String> row : cells.subList(1, cells.size())) {
            List<JsonNode> values = new ArrayList<>();
            for (int i = 0; i < width; i++) {
                values.add(i < row.size() ? valueOf(row.get(i)) : NullNode.getInstance());
            }
            rows.add(values);
        }
        return new TableData(List.copyOf(columns), rows);
    }

    private static String cut(String name) {
        if (name.length() <= MAX_COLUMN_NAME) {
            return name;
        }
        boolean splitsPair = Character.isHighSurrogate(name.charAt(MAX_COLUMN_NAME - 1));
        return name.substring(0, splitsPair ? MAX_COLUMN_NAME - 1 : MAX_COLUMN_NAME);
    }

    private static JsonNode valueOf(String cell) {
        if (cell.isEmpty()) {
            return NullNode.getInstance();
        }
        return NUMBER.matcher(cell).matches() ? JsonNodeFactory.withExactBigDecimals(true).numberNode(
                new BigDecimal(cell)) : JsonNodeFactory.instance.textNode(cell);
    }

    /**
     * The array of row objects {@link #parse} reads back. Every row repeats every column name, so it stops before the
     * row that would take the written array past {@code maxCharacters}: fewer rows than the table's mean it was cut.
     */
    public ArrayNode toJson(int maxCharacters) {
        ArrayNode table = JSON.createArrayNode();
        long characters = 2;
        for (List<JsonNode> row : rows) {
            ObjectNode node = JSON.createObjectNode();
            for (int i = 0; i < columns.size(); i++) {
                node.set(columns.get(i), row.get(i));
            }
            characters += node.toString().length() + 1L;
            if (characters > maxCharacters) {
                break;
            }
            table.add(node);
        }
        return table;
    }

    /** The cell as a reader sees it: empty for null, plain digits for a number. */
    public static String display(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        return value.isNumber() ? value.decimalValue().toPlainString() : value.asText();
    }
}
