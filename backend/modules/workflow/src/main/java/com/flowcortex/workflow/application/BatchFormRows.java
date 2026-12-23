package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Reads the rows of a batch of a workflow that has an input form: each row is a JSON object of field key to answer,
 * or the first row is a header of field keys or names and each later one holds the cells of one run. An empty cell is
 * left out, so the field's default applies. Every row is checked before the batch is stored.
 */
final class BatchFormRows {

    /** Most refused answers one response names; a wrong column would otherwise repeat for every row. */
    static final int MAX_ERRORS = 50;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<LinkedHashMap<String, Object>> ROW = new TypeReference<>() { };

    private BatchFormRows() {
    }

    /** The answers of one row, or why the whole row is refused; exactly one is set. */
    private record Row(Map<String, Object> answers, LocalizedMessage reason) {
    }

    /**
     * One JSON object text per run, in row order. Blank lines hold no run but count in the line a refusal names.
     * @throws UnprocessableEntityException {@link InputAnswers#CODE}, its errors keyed {@code rows[2].values.key}
     *     with the row counted from 0 as the batch counts its runs
     */
    static List<String> of(List<InputField> fields, List<String> lines) {
        List<Integer> filled = IntStream.range(0, lines.size()).filter(at -> !lines.get(at).isBlank()).boxed()
                .toList();
        String first = filled.isEmpty() ? "" : lines.get(filled.getFirst());
        List<Row> rows = new ArrayList<>();
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        if (first.stripLeading().startsWith("{")) {
            filled.forEach(at -> rows.add(object(lines.get(at), rows.size() + 1)));
        } else {
            char separator = separatorOf(first);
            List<String> header = cells(first.replace("\uFEFF", ""), separator).stream()
                    .map(name -> keyOf(fields, name)).toList();
            filled.stream().skip(1)
                    .forEach(at -> rows.add(record(header, cells(lines.get(at), separator), at + 1)));
        }
        if (rows.isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.batch.input.noRows"),
                    InputAnswers.CODE);
        }
        List<String> stored = new ArrayList<>();
        for (int index = 0; index < rows.size() && errors.size() < MAX_ERRORS; index++) {
            String path = "rows[" + index + "]";
            Row row = rows.get(index);
            if (row.reason() != null) {
                errors.put(path, row.reason());
                continue;
            }
            InputAnswers.errors(fields, row.answers()).forEach((field, reason) -> {
                if (errors.size() < MAX_ERRORS) {
                    errors.put(path + "." + field, reason);
                }
            });
            stored.add(InputAnswers.write(row.answers()));
        }
        if (!errors.isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("workflow.form.batch.invalid"),
                    InputAnswers.CODE, errors);
        }
        return stored;
    }

    private static Row object(String line, int number) {
        try {
            Map<String, Object> answers = JSON.readValue(line, ROW);
            if (answers != null) {
                return new Row(answers, null);
            }
        } catch (JsonProcessingException e) {
            // Refused below, like a row that is the JSON null.
        }
        return new Row(null, new LocalizedMessage("workflow.form.batch.rowNotAnswers", number));
    }

    private static Row record(List<String> header, List<String> cells, int line) {
        if (cells.size() > header.size()) {
            return new Row(null, new LocalizedMessage("workflow.form.batch.tooManyCells", line));
        }
        Map<String, Object> answers = new LinkedHashMap<>();
        for (int column = 0; column < cells.size(); column++) {
            if (!cells.get(column).isBlank()) {
                answers.put(header.get(column), cells.get(column));
            }
        }
        return new Row(answers, null);
    }

    private static String keyOf(List<InputField> fields, String name) {
        return fields.stream()
                .filter(field -> field.key().equals(name) || field.label().equalsIgnoreCase(name))
                .map(InputField::key).findFirst().orElse(name);
    }

    /** A spreadsheet saves a tab or a semicolon where the comma is the decimal sign. */
    private static char separatorOf(String header) {
        if (header.indexOf('\t') >= 0) {
            return '\t';
        }
        return header.indexOf(',') < 0 && header.indexOf(';') >= 0 ? ';' : ',';
    }

    /** The cells of one line; a quoted cell may hold the separator and doubled quotes, not a line break. */
    static List<String> cells(String line, char separator) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int at = 0; at < line.length(); at++) {
            char c = line.charAt(at);
            if (quoted && c == '"' && at + 1 < line.length() && line.charAt(at + 1) == '"') {
                cell.append('"');
                at++;
            } else if (c == '"' && (quoted || cell.toString().isBlank())) {
                quoted = !quoted;
            } else if (c == separator && !quoted) {
                cells.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString().strip());
        return cells;
    }
}
